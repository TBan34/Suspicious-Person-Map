package suspiciouspersonmap.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import suspiciouspersonmap.exception.GeocodingException;
import suspiciouspersonmap.model.GeoPoint;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.RequestMatcher;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriUtils;

import java.net.URI;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class GeocodeServiceTest {

    private static final String API_KEY = "test-secret-geocoding-api-key";
    private static final String PREFECTURE = "福岡県";
    private static final String MUNICIPALITY = "福岡市中央区";
    private static final String TOWN_AREA = "天神1丁目";
    private static final String BLOCK_AND_HOUSE_NUMBER = "1-1";

    /**
     * 1回目は ZERO_RESULTS、2回目は types に route を含む結果が1件返る。
     * その都度住所を短縮し、3回目の検索で得た座標を返すことを確認する。
     * 調査用ログを有効にしてもAPIキーと完全なリクエストURIが出力されないことを確認する。
     */
    @Test
    void fallsBackToShorterAddressesWithoutLoggingApiKeyOrRequestUri() {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.createServer(restTemplate);
        String baseAddress = PREFECTURE + MUNICIPALITY + TOWN_AREA;
        server.expect(addressIs(baseAddress + "1-1")).andRespond(withSuccess("""
            {"status":"ZERO_RESULTS","results":[]}
            """, MediaType.APPLICATION_JSON));
        // route の除外漏れを検出するため、3回目の検索結果とは異なる座標を指定する。
        server.expect(addressIs(baseAddress + "1")).andRespond(withSuccess("""
            {"status":"OK","results":[{"types":["route"],"geometry":{"location":{"lat":33,"lng":130}}}]}
            """, MediaType.APPLICATION_JSON));
        server.expect(addressIs(baseAddress)).andRespond(withSuccess("""
            {"status":"OK","results":[{"types":["street_address"],"geometry":{"location":{"lat":33.5902,"lng":130.4017}}}]}
            """, MediaType.APPLICATION_JSON));
        GeocodeService geocodeService = createGeocodeService(restTemplate);

        // 調査時にだけ出るログも含めて、認証情報の漏えいを検証する。
        Logger logger = (Logger) LoggerFactory.getLogger(GeocodeService.class);
        Level originalLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.setLevel(Level.DEBUG);
        logger.addAppender(appender);

        try {
            GeoPoint point = geocodeService.getLatLng(
                PREFECTURE,
                MUNICIPALITY,
                TOWN_AREA,
                BLOCK_AND_HOUSE_NUMBER
            );

            assertThat(point.getLatitude()).isEqualTo(33.5902);
            assertThat(point.getLongitude()).isEqualTo(130.4017);
            server.verify();
            assertThat(appender.list).allSatisfy(event -> assertThat(event.getFormattedMessage())
                .doesNotContain(API_KEY, "key=", "https://maps.googleapis.com/maps/api/geocode/json"));
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(originalLevel);
            appender.stop();
        }
    }

    /**
     * Geocoding API に渡す住所を、リクエストと同じUTF-8でエンコードして照合する。
     *
     * @param expectedAddress その試行で検索する住所
     * @return 住所のクエリパラメーターを照合する条件
     */
    private RequestMatcher addressIs(String expectedAddress) {
        return queryParam("address", UriUtils.encodeQueryParam(expectedAddress, StandardCharsets.UTF_8));
    }

    /**
     * API異常では次の住所候補を試さず、詳細のない応答でもステータスと使用した住所が例外に残る。
     *
     * @param status 検索を中止するAPIステータス
     */
    @ParameterizedTest
    @ValueSource(strings = {"OVER_DAILY_LIMIT", "OVER_QUERY_LIMIT", "REQUEST_DENIED", "INVALID_REQUEST", "UNKNOWN_ERROR"})
    void stopsAtApiError(String status) {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.createServer(restTemplate);
        // 番地を短縮できる入力に対して、最初のリクエストだけを許可する。
        server.expect(anything()).andRespond(withSuccess("""
            {"status":"%s","results":[]}
            """.formatted(status), MediaType.APPLICATION_JSON));
        GeocodeService service = createGeocodeService(restTemplate);

        GeocodingException exception = assertThrows(GeocodingException.class,
            () -> service.getLatLng(PREFECTURE, MUNICIPALITY, TOWN_AREA, BLOCK_AND_HOUSE_NUMBER));

        server.verify();
        assertThat(exception.getAddress()).isEqualTo("福岡県福岡市中央区天神1丁目1-1");
        assertThat(exception.getMessage()).contains("status=" + status).doesNotContain("error_message");
    }

    /**
     * APIキー付きURIを含む通信例外が、上位でログ出力される例外のメッセージや原因に残らないことを確認する。
     */
    @Test
    void doesNotRetainApiKeyContainingCommunicationException() {
        RestTemplate restTemplate = new RestTemplate() {
            /**
             * APIキー付きURIを含む通信例外を送出し、情報漏えいの可能性を再現する。
             *
             * @param url Geocoding API のリクエストURI
             * @param responseType レスポンスの変換先クラス
             * @return 例外を送出するためレスポンスなし
             */
            @Override
            public <T> T getForObject(URI url, Class<T> responseType) {
                throw new RestClientException("通信失敗: " + url);
            }
        };
        GeocodeService geocodeService = createGeocodeService(restTemplate);

        GeocodingException exception = assertThrows(
            GeocodingException.class,
            () -> geocodeService.getLatLng(
                PREFECTURE,
                MUNICIPALITY,
                TOWN_AREA,
                BLOCK_AND_HOUSE_NUMBER
            )
        );

        assertThat(exception.getMessage())
            .contains("exceptionType=RestClientException")
            .doesNotContain(API_KEY)
            .doesNotContain("key=");
        assertThat(exception.getAddress())
            .isEqualTo("福岡県福岡市中央区天神1丁目1-1");
        assertThat(exception.getCause()).isNull();
    }

    /**
     * 許容する住所候補がすべて不採用の場合に、市区町村へ広げず専用例外を送出することを確認する。
     */
    @Test
    void throwsDedicatedExceptionWhenAllAcceptableCandidatesFail() {
        RestTemplate restTemplate = new RestTemplate() {
            /**
             * 外部通信を行わず、住所を特定できない固定レスポンスを返す。
             *
             * @param url Geocoding API のリクエストURI
             * @param responseType レスポンスの変換先クラス
             * @return ZERO_RESULTS を含むテスト用レスポンス
             */
            @Override
            public <T> T getForObject(URI url, Class<T> responseType) {
                return responseType.cast("{\"status\":\"ZERO_RESULTS\",\"results\":[]}");
            }
        };
        GeocodeService geocodeService = createGeocodeService(restTemplate);

        GeocodingException exception = assertThrows(
            GeocodingException.class,
            () -> geocodeService.getLatLng(
                PREFECTURE,
                MUNICIPALITY,
                TOWN_AREA,
                BLOCK_AND_HOUSE_NUMBER
            )
        );

        assertThat(exception.getMessage())
            .isEqualTo("入力された住所の範囲では有効な位置情報を取得できませんでした");
        assertThat(exception.getAddress())
            .isEqualTo("福岡県福岡市中央区天神1丁目1-1");
    }

    /**
     * 指定された RestTemplate とテスト用APIキーを持つ GeocodeService を生成する。
     *
     * @param restTemplate Geocoding API 呼び出しに使用する RestTemplate
     * @return テスト用APIキーを設定した GeocodeService
     */
    private GeocodeService createGeocodeService(RestTemplate restTemplate) {
        GeocodeService geocodeService = new GeocodeService(
            restTemplate,
            new ObjectMapper(),
            new GeocodingAddressCandidateGenerator(new AddressNormalizer())
        );
        ReflectionTestUtils.setField(geocodeService, "apiKey", API_KEY);
        return geocodeService;
    }
}
