package suspiciouspersonmap.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.apache.commons.lang3.StringUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.MockServerRestTemplateCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import suspiciouspersonmap.entity.ReportEntity;
import suspiciouspersonmap.exception.GeocodingException;
import suspiciouspersonmap.model.GeoPoint;
import suspiciouspersonmap.repository.ReportRepository;
import suspiciouspersonmap.service.GeocodeService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@SpringBootTest
@ActiveProfiles("test")
@Import(LineWebhookProcessingTest.LineWebhookTestConfiguration.class)
class LineWebhookProcessingTest {

    // test Profileの署名検証に使用するダミーのチャネルシークレット。
    private static final String TEST_CHANNEL_SECRET = "test-line-channel-secret";
    // test ProfileでLINE返信の認証に使用するダミーのアクセストークン。
    private static final String TEST_CHANNEL_ACCESS_TOKEN = "test-line-channel-access-token";
    // コミットが完了したイベントに期待する返信文言。
    private static final String REGISTRATION_SUCCESS_MESSAGE = "不審者情報の登録に成功しました。";
    // 登録に失敗したイベントに期待する返信文言。
    private static final String REGISTRATION_ERROR_MESSAGE = "エラーが発生したため、不審者情報を登録できませんでした。";
    // 既存のControllerテストで登録可能なことを確認している不審者情報。
    private static final String VALID_REPORT_MESSAGE = "2025年9月8日午後6時10分、福岡市中央区天神1丁目1-1付近の路上で、"
        + "女性が男から「何年生？」と声をかけられました。";
    // 非同期処理の不具合でテストが停止し続けることを防ぐ待機上限。製品のタイムアウト設定ではない。
    private static final Duration TEST_WAIT_TIMEOUT = Duration.ofSeconds(5);

    @Autowired
    private LineController lineController;

    @Autowired
    private ReportRepository reportRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MockServerRestTemplateCustomizer replyHttpCustomizer;

    @Autowired
    private TrackingTaskExecutor taskExecutor;

    @MockitoBean
    private GeocodeService geocodeService;

    private ListAppender<ILoggingEvent> logAppender;
    private MockRestServiceServer replyServer;

    /**
     * DBを空にし、外部Geocodingの代替とアプリケーションログの収集を準備する。
     * レスポンス: なし。
     */
    @BeforeEach
    void setUp() {
        reportRepository.deleteAll();
        replyServer = replyHttpCustomizer.getServer();
        replyServer.reset();
        when(geocodeService.getLatLng(anyString(), anyString(), anyString(), any()))
            .thenReturn(new GeoPoint(33.5, 130.4));
        logAppender = new ListAppender<>();
        logAppender.start();
        ((Logger) LoggerFactory.getLogger("suspiciouspersonmap")).addAppender(logAppender);
    }

    /**
     * 非同期処理の完了後にログ収集を解除し、後続テストへ登録データを残さない。
     * レスポンス: なし。
     */
    @AfterEach
    void tearDown() throws Exception {
        try {
            // ログ収集の解除やDBの後片付けと競合しないよう、非同期処理の完了を待つ。
            taskExecutor.awaitCompletion();
        } finally {
            // 完了待ちで例外が出た場合も、テスト用のログ収集を解除する。
            ((Logger) LoggerFactory.getLogger("suspiciouspersonmap")).detachAppender(logAppender);
            logAppender.stop();

            // 次のテストが空のDBから始められるよう、登録データを削除する。
            reportRepository.deleteAll();

            // 各テストで期待したLINE返信がすべて送られたことを確認する。
            replyServer.verify();
        }
    }

    /**
     * 登録処理の完了前に200を返し、待機中のWebhookとは別のWebhookを並行して保存できることを確認する。
     */
    @Test
    void acceptsWebhookBeforeRegistrationCompletesAndProcessesAnotherWebhook() throws Exception {
        // 最初の登録を保留するため、別のWebhookへの返信が先に届く。
        ObjectNode waitingEvent = createEvent("sender-waiting");
        ObjectNode parallelEvent = createEvent("sender-parallel");
        expectReply(parallelEvent, REGISTRATION_SUCCESS_MESSAGE);
        expectReply(waitingEvent, REGISTRATION_SUCCESS_MESSAGE);

        CountDownLatch firstRegistrationStarted = new CountDownLatch(1);
        CountDownLatch releaseFirstRegistration = new CountDownLatch(1);
        when(geocodeService.getLatLng(anyString(), anyString(), anyString(), any()))
            .thenAnswer(invocation -> {
                firstRegistrationStarted.countDown();
                releaseFirstRegistration.await();
                return new GeoPoint(33.5, 130.4);
            })
            .thenReturn(new GeoPoint(33.5, 130.4));

        Future<?> firstTask;
        try {
            firstTask = assertTimeoutPreemptively(TEST_WAIT_TIMEOUT,
                () -> acceptEvents(waitingEvent));
            assertThat(firstRegistrationStarted.await(TEST_WAIT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)).isTrue();
            assertThat(reportRepository.findAll()).isEmpty();

            Future<?> secondTask = assertTimeoutPreemptively(TEST_WAIT_TIMEOUT,
                () -> acceptEvents(parallelEvent));
            secondTask.get(TEST_WAIT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            assertThat(reportRepository.findAll()).extracting(ReportEntity::getUserId)
                .containsExactly("sender-parallel");
        } finally {
            releaseFirstRegistration.countDown();
        }

        firstTask.get(TEST_WAIT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        assertThat(reportRepository.findAll()).extracting(ReportEntity::getUserId)
            .containsExactlyInAnyOrder("sender-waiting", "sender-parallel");
        assertThat(errorEvents()).isEmpty();
    }

    /**
     * 同じWebhookに含まれる正常イベントをすべて保存し、それぞれに成功を返信することを確認する。
     */
    @Test
    void savesAllValidEvents() throws Exception {
        ObjectNode[] events = {createEvent("sender-first"), createEvent("sender-second"), createEvent("sender-third")};
        for (ObjectNode event : events) {
            expectReply(event, REGISTRATION_SUCCESS_MESSAGE);
        }
        processEvents(events);

        assertThat(reportRepository.findAll()).extracting(ReportEntity::getUserId)
            .containsExactlyInAnyOrder("sender-first", "sender-second", "sender-third");
        assertThat(errorEvents()).isEmpty();
    }

    /**
     * 途中のイベントが失敗しても前後の登録と各イベントへの返信を続け、成功ログには保存されたIDだけが残ることを確認する。
     *
     * @param failureType 失敗させるイベントの処理箇所
     * @param expectedStage エラーログに記録される処理段階
     */
    @ParameterizedTest
    @CsvSource({
        "timestamp,report_message_transformation",
        "parsing,report_message_transformation",
        "geocoding,geocoding",
        "database,database_save",
        "commit,webhook_event_processing"
    })
    void savesValidEventsBeforeAndAfterFailure(String failureType, String expectedStage) throws Exception {
        ObjectNode failedEvent = createEvent("sender-failed");
        switch (failureType) {
            case "timestamp" -> failedEvent.remove("timestamp");
            case "parsing" -> ((ObjectNode) failedEvent.path("message")).put("text",
                VALID_REPORT_MESSAGE.replace("2025年9月8日", "2025年2月30日"));
            case "geocoding" -> when(geocodeService.getLatLng(anyString(), anyString(), anyString(), any()))
                .thenReturn(new GeoPoint(33.5, 130.4))
                .thenThrow(new GeocodingException("test geocoding failure", "test address"))
                .thenReturn(new GeoPoint(33.5, 130.4));
            // Entityのuser_id列（255文字）の制約違反で実際のDB保存を失敗させる。
            case "database" -> ((ObjectNode) failedEvent.path("source")).put("userId", "x".repeat(256));
            case "commit" -> when(geocodeService.getLatLng(anyString(), anyString(), anyString(), any()))
                .thenReturn(new GeoPoint(33.5, 130.4))
                .thenAnswer(invocation -> geocodeWithCommitFailure())
                .thenReturn(new GeoPoint(33.5, 130.4));
            default -> throw new IllegalArgumentException("未知のテストケースです");
        }

        ObjectNode beforeEvent = createEvent("sender-before");
        ObjectNode afterEvent = createEvent("sender-after");
        expectReply(beforeEvent, REGISTRATION_SUCCESS_MESSAGE);
        expectReply(failedEvent, REGISTRATION_ERROR_MESSAGE);
        expectReply(afterEvent, REGISTRATION_SUCCESS_MESSAGE);
        processEvents(beforeEvent, failedEvent, afterEvent);

        List<ReportEntity> savedReports = reportRepository.findAll();
        assertThat(savedReports).extracting(ReportEntity::getUserId)
            .containsExactlyInAnyOrder("sender-before", "sender-after");
        // flush後にコミットが失敗した場合も、取り消された不審者情報のIDを成功ログに残さない。
        assertLoggedReportIds(savedReports);
        assertThat(errorEvents()).hasSize(1);
        assertThat(errorEvents().get(0).getFormattedMessage()).contains("stage=" + expectedStage)
            .doesNotContain("sender-before", "sender-failed", "sender-after", "x".repeat(256), "private-test-value");
        if (failureType.equals("commit")) {
            assertThat(errorEvents().get(0).getThrowableProxy()).isNull();
        }
    }

    /**
     * 登録項目を持たないイベントを無視した後も、正常イベントを保存することを確認する。
     */
    @Test
    void savesValidEventAfterIgnoredEvent() throws Exception {
        ObjectNode afterEvent = createEvent("sender-after");
        expectReply(afterEvent, REGISTRATION_SUCCESS_MESSAGE);
        processEvents(objectMapper.createObjectNode(), afterEvent);

        assertThat(reportRepository.findAll()).extracting(ReportEntity::getUserId)
            .containsExactly("sender-after");
        assertThat(errorEvents()).isEmpty();
    }

    /**
     * 全イベントが失敗する場合も各イベントのエラーを一度ずつ記録し、保存しないことを確認する。
     */
    @Test
    void logsEachFailureWhenAllEventsFail() throws Exception {
        ObjectNode firstEvent = createEvent("sender-first");
        firstEvent.remove("timestamp");
        ObjectNode secondEvent = createEvent("sender-second");
        secondEvent.put("timestamp", "invalid-timestamp");

        expectReply(firstEvent, REGISTRATION_ERROR_MESSAGE);
        expectReply(secondEvent, REGISTRATION_ERROR_MESSAGE);
        processEvents(firstEvent, secondEvent);

        assertThat(reportRepository.findAll()).isEmpty();
        assertThat(errorEvents()).hasSize(2).allSatisfy(event ->
            assertThat(event.getFormattedMessage()).contains("error=INVALID_DATETIME")
                .doesNotContain("sender-first", "sender-second", "invalid-timestamp"));
    }

    /**
     * 最初の返信が失敗しても、次の失敗への返信と後続の正常イベントの保存を続けることを確認する。
     */
    @Test
    void continuesRepliesAndRegistrationAfterReplyFailure() throws Exception {
        ObjectNode firstEvent = createEvent("sender-first");
        firstEvent.remove("timestamp");
        ObjectNode secondEvent = createEvent("sender-second");
        secondEvent.remove("timestamp");
        ObjectNode afterEvent = createEvent("sender-after");
        expectReply(firstEvent, REGISTRATION_ERROR_MESSAGE, withStatus(HttpStatus.BAD_REQUEST)
            .body(TEST_CHANNEL_ACCESS_TOKEN + " " + firstEvent.path("replyToken").asText()));
        expectReply(secondEvent, REGISTRATION_ERROR_MESSAGE);
        expectReply(afterEvent, REGISTRATION_SUCCESS_MESSAGE);

        processEvents(firstEvent, secondEvent, afterEvent);

        assertThat(reportRepository.findAll()).extracting(ReportEntity::getUserId)
            .containsExactly("sender-after");
        assertThat(errorEvents()).hasSize(3).allSatisfy(event -> {
            assertThat(event.getFormattedMessage()).doesNotContain(TEST_CHANNEL_ACCESS_TOKEN,
                firstEvent.path("replyToken").asText(), secondEvent.path("replyToken").asText());
            assertThat(event.getThrowableProxy()).isNull();
        });
        assertThat(errorEvents()).filteredOn(event -> event.getFormattedMessage().contains("stage=line_reply"))
            .singleElement().satisfies(event -> assertThat(event.getFormattedMessage()).contains("httpStatus=400"));
    }

    /**
     * 成功返信が失敗しても登録と成功ログを保持し、エラー返信を追加せずに次のイベントを登録・返信することを確認する。
     */
    @Test
    void keepsRegisteredReportAndContinuesAfterSuccessReplyFailure() throws Exception {
        ObjectNode firstEvent = createEvent("sender-first");
        ObjectNode secondEvent = createEvent("sender-second");
        expectReply(firstEvent, REGISTRATION_SUCCESS_MESSAGE, withStatus(HttpStatus.BAD_REQUEST));
        expectReply(secondEvent, REGISTRATION_SUCCESS_MESSAGE);

        processEvents(firstEvent, secondEvent);

        List<ReportEntity> savedReports = reportRepository.findAll();
        assertThat(savedReports).extracting(ReportEntity::getUserId)
            .containsExactlyInAnyOrder("sender-first", "sender-second");
        assertLoggedReportIds(savedReports);
        assertThat(errorEvents()).singleElement().satisfies(event ->
            assertThat(event.getFormattedMessage()).contains("stage=line_reply", "httpStatus=400"));
    }

    /**
     * 応答トークンが欠落して返信できなくても、エラーを記録して後続イベントを保存することを確認する。
     */
    @Test
    void savesValidEventAfterMissingReplyToken() throws Exception {
        ObjectNode failedEvent = createEvent("sender-failed");
        failedEvent.remove("timestamp");
        failedEvent.remove("replyToken");

        ObjectNode afterEvent = createEvent("sender-after");
        expectReply(afterEvent, REGISTRATION_SUCCESS_MESSAGE);
        processEvents(failedEvent, afterEvent);

        assertThat(reportRepository.findAll()).extracting(ReportEntity::getUserId)
            .containsExactly("sender-after");
        assertThat(errorEvents()).hasSize(2);
        assertThat(errorEvents()).filteredOn(event -> event.getFormattedMessage().contains("stage=line_reply"))
            .singleElement().satisfies(event ->
                assertThat(event.getFormattedMessage()).contains("reason=missing_reply_token"));
    }

    /**
     * グループ投稿でも、各イベントの応答トークンで登録の成功・失敗を返信することを確認する。
     */
    @Test
    void repliesToGroupEvents() throws Exception {
        ObjectNode validEvent = createEvent("sender-valid");
        ObjectNode failedEvent = createEvent("sender-failed");
        for (ObjectNode event : List.of(validEvent, failedEvent)) {
            ((ObjectNode) event.path("source")).put("type", "group").put("groupId", "test-group-id");
        }
        failedEvent.remove("timestamp");
        expectReply(validEvent, REGISTRATION_SUCCESS_MESSAGE);
        expectReply(failedEvent, REGISTRATION_ERROR_MESSAGE);

        processEvents(validEvent, failedEvent);

        assertThat(reportRepository.findAll()).extracting(ReportEntity::getUserId)
            .containsExactly("sender-valid");
        assertThat(errorEvents()).hasSize(1);
    }

    /**
     * 既存の解析規則で登録できる単一イベントを生成する。
     *
     * @param userId 登録元を識別するテスト用ユーザーID
     * @return 登録可能なイベントJSON
     */
    private ObjectNode createEvent(String userId) {
        ObjectNode event = objectMapper.createObjectNode();
        event.put("type", "message");
        event.put("timestamp", 1792897200000L);
        event.put("replyToken", "test-reply-token-" + userId);
        event.putObject("source").put("type", "user").put("userId", userId);
        event.putObject("message").put("type", "text").put("text", VALID_REPORT_MESSAGE);
        return event;
    }

    /**
     * 指定イベントへの返信をLINE APIが受け付ける場合の検証を準備する。
     * レスポンス: なし。
     *
     * @param event 返信対象のイベント
     * @param expectedText 登録結果に対応する返信文言
     */
    private void expectReply(JsonNode event, String expectedText) {
        expectReply(event, expectedText, withSuccess("{}", MediaType.APPLICATION_JSON));
    }

    /**
     * 登録トランザクションの外で送信される返信の宛先と文言を検証し、LINE APIの応答を差し替える。
     * レスポンス: なし。
     *
     * @param event 返信対象のイベント
     * @param expectedText 登録結果に対応する返信文言
     * @param responseCreator LINE APIの応答または通信障害の再現方法
     */
    private void expectReply(JsonNode event, String expectedText, ResponseCreator responseCreator) {
        replyServer.expect(requestTo("https://api.line.me/v2/bot/message/reply"))
            .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer " + TEST_CHANNEL_ACCESS_TOKEN))
            .andExpect(jsonPath("$.replyToken").value(event.path("replyToken").asText()))
            .andExpect(jsonPath("$.messages[0].text").value(expectedText))
            .andExpect(request -> assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse())
            .andRespond(responseCreator);
    }

    /**
     * Geocodingの結果を返し、現在のトランザクションのコミット直前に障害を発生させる。
     *
     * @return テスト用の座標
     */
    private GeoPoint geocodeWithCommitFailure() {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            /**
             * コミット直前の障害を再現し、保存済みの行もロールバックさせる。レスポンス: なし。
             *
             * @param readOnlyFlg 読み取り専用トランザクションかどうか
             */
            @Override
            public void beforeCommit(boolean readOnlyFlg) {
                throw new TransactionSystemException("test commit failure: private-test-value");
            }
        });
        return new GeoPoint(33.5, 130.4);
    }

    /**
     * 署名付きWebhookのHTTP 200応答を確認し、登録・返信が完了するまで待つ。
     * レスポンス: なし。
     *
     * @param events 同じWebhookへ含めるイベント
     */
    private void processEvents(JsonNode... events) throws Exception {
        acceptEvents(events).get(TEST_WAIT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
    }

    /**
     * イベントを一つの署名付きWebhookへまとめ、実際のControllerで受付のHTTP 200応答を確認する。
     *
     * @param events 同じWebhookへ含めるイベント
     * @return 受け付けた登録・返信処理の完了を確認するタスク
     */
    private Future<?> acceptEvents(JsonNode... events) throws Exception {
        ObjectNode root = objectMapper.createObjectNode();
        ArrayNode eventArray = root.putArray("events");
        for (JsonNode event : events) {
            eventArray.add(event);
        }
        String body = objectMapper.writeValueAsString(root);
        ResponseEntity<String> response = lineController.callback(body, createSignature(body));
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isEqualTo("OK");
        return taskExecutor.latestTask();
    }

    /**
     * test ProfileのダミーシークレットでWebhook本文に署名する。
     *
     * @param body 署名対象のWebhook本文
     * @return Base64形式の署名
     */
    private String createSignature(String body) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(TEST_CHANNEL_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return Base64.getEncoder().encodeToString(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
    }

    /**
     * 登録成功のINFOログに残ったIDと、コミット後にDBから取得した不審者情報のIDを照合する。
     * レスポンス: なし。
     *
     * @param savedReports 保存済みの不審者情報
     */
    private void assertLoggedReportIds(List<ReportEntity> savedReports) {
        List<String> loggedIds = logAppender.list.stream()
            .filter(event -> event.getLevel() == Level.INFO)
            .map(ILoggingEvent::getFormattedMessage)
            .filter(message -> message.contains("reportId="))
            .map(message -> StringUtils.substringAfter(message, "reportId="))
            .toList();
        assertThat(loggedIds).containsExactlyInAnyOrderElementsOf(
            savedReports.stream().map(report -> report.getId().toString()).toList());
    }

    /**
     * アプリケーションが記録したERRORログを取得する。
     *
     * @return ERRORレベルのログ一覧
     */
    private List<ILoggingEvent> errorEvents() {
        return logAppender.list.stream().filter(event -> event.getLevel() == Level.ERROR).toList();
    }

    /**
     * LINE返信のHTTP通信を差し替え、バックグラウンド処理の完了を観測するテスト設定。
     */
    @TestConfiguration(proxyBeanMethods = false)
    static class LineWebhookTestConfiguration {

        /**
         * 並行処理を検証できる2スレッドの実行基盤を生成し、Springに初期化・終了を委ねる。
         *
         * @return 実際に別スレッドで処理し、完了を待てるタスク実行基盤
         */
        @Bean(name = "applicationTaskExecutor")
        TrackingTaskExecutor taskExecutor() {
            TrackingTaskExecutor executor = new TrackingTaskExecutor();
            executor.setCorePoolSize(2);
            executor.setMaxPoolSize(2);
            executor.setThreadNamePrefix("webhook-test-");
            return executor;
        }

        /**
         * 返信サービスのHTTPクライアントをテスト用送受信先へ接続する。
         *
         * @return LINE返信のHTTP送受信を検証するCustomizer
         */
        @Bean
        MockServerRestTemplateCustomizer replyHttpCustomizer() {
            return new MockServerRestTemplateCustomizer();
        }
    }

    /**
     * 実際のスレッドプールでタスクを実行し、テストから完了を観測できるようにする。
     */
    static class TrackingTaskExecutor extends ThreadPoolTaskExecutor {

        private final List<FutureTask<Void>> submittedTasks = new CopyOnWriteArrayList<>();

        /**
         * 渡されたタスクを別スレッドで実行し、完了確認のために保持する。レスポンス: なし。
         *
         * @param task 実行対象の処理
         */
        @Override
        public void execute(Runnable task) {
            FutureTask<Void> trackedTask = new FutureTask<>(task, null);
            super.execute(trackedTask);
            submittedTasks.add(trackedTask);
        }

        /**
         * 最後に受け付けたタスクを取得する。
         *
         * @return 完了確認用のタスク
         */
        Future<?> latestTask() {
            return submittedTasks.get(submittedTasks.size() - 1);
        }

        /**
         * 受け付けた全タスクの完了を確認して、テスト間に処理を持ち越さない。レスポンス: なし。
         */
        void awaitCompletion() throws Exception {
            try {
                for (FutureTask<Void> task : submittedTasks) {
                    task.get(TEST_WAIT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
                }
            } finally {
                submittedTasks.clear();
            }
        }
    }
}
