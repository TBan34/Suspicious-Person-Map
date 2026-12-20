package suspiciouspersonmap.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import suspiciouspersonmap.dto.ReportDto;
import suspiciouspersonmap.entity.ReportEntity;
import suspiciouspersonmap.repository.ReportRepository;
import suspiciouspersonmap.service.ReportService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReportControllerTest {

    /**
     * 不審者情報の取得結果に、保存されているLINEユーザーIDが含まれないことを確認する。
     */
    @Test
    void getReportsDoesNotExposeLineUserId() throws Exception {
        ReportEntity report = createReport(1, "福岡県", "福岡市中央区", "天神", null);
        report.setUserId("line-user-id");
        report.setDescription("不審者情報");

        ReportController controller = createController(List.of(report));
        ObjectMapper objectMapper = new ObjectMapper();
        String responseBody = objectMapper.writeValueAsString(controller.getReports());
        JsonNode response = objectMapper.readTree(responseBody);

        assertThat(response.get(0).has("userId")).isFalse();
        assertThat(response.get(0).get("description").asText()).isEqualTo("不審者情報");
    }

    /**
     * GET /api/reports が市区町村、町域名、丁目、番地、同じ住所の ID の順に返すことを確認する。
     */
    @Test
    void getReportsReturnsReportsInAddressOrder() throws Exception {
        // 「2番」と「2番地」は同じ番地として ID 順に並び、どちらも「10番地」より前になる。
        ReportController controller = createController(List.of(
            createReport(20, "福岡県", "福岡市南区", "高宮10丁目", "1番"),
            createReport(12, "福岡県", "福岡市南区", "高宮2丁目", "10番地"),
            createReport(40, "福岡県", "福岡市中央区", "天神", null),
            createReport(25, "福岡県", "福岡市南区", "高宮2丁目", "2番"),
            createReport(21, "福岡県", "福岡市南区", "高宮2丁目", "2番地"),
            // 町域名を丁目より先に比較するため、「井尻3丁目」は「高宮2丁目」より前になる。
            createReport(11, "福岡県", "福岡市南区", "井尻3丁目", null),
            // 県名が未設定でも市区町村順で先頭になる。
            createReport(7, null, "北九州市", "魚町", null)
        ));

        MockMvcBuilders.standaloneSetup(controller).build().perform(get("/api/reports"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[*].id").value(contains(7, 40, 11, 21, 25, 12, 20)));
    }

    /**
     * 同じ町域では丁目を省略した住所が先に並び、同じ丁目では番地を省略した住所が先に並ぶことを確認する。
     */
    @Test
    void getReportsSortsOmittedAddressNumbersFirst() {
        ReportController controller = createController(List.of(
            createReport(1, "福岡県", "福岡市南区", "高宮2丁目", "2番"),
            createReport(2, "福岡県", "福岡市南区", "高宮2丁目", null),
            createReport(3, "福岡県", "福岡市南区", "高宮", null)
        ));

        assertThat(controller.getReports()).extracting(ReportDto::getId)
            .containsExactly(3L, 2L, 1L);
    }

    /**
     * 指定した不審者情報を返す ReportRepository のスタブを使って、テスト用のコントローラーを作成する。
     *
     * @param reports データベースから取得したものとして扱う不審者情報の一覧
     * @return テスト対象のコントローラー
     */
    private ReportController createController(List<ReportEntity> reports) {
        ReportRepository reportRepository = mock(ReportRepository.class);
        when(reportRepository.findAll()).thenReturn(reports);
        ReportService reportService = new ReportService(reportRepository, null, null);
        return new ReportController(reportService);
    }

    /**
     * 一覧の表示順を検証するための不審者情報を作る。
     *
     * @param id 不審者情報の ID
     * @param prefecture 都道府県名
     * @param municipality 市区町村名
     * @param townArea 町域・丁目
     * @param blockAndHouseNumber 番地・号
     * @return 指定の ID と住所を持つ不審者情報 Entity
     */
    private ReportEntity createReport(
            long id, String prefecture, String municipality, String townArea, String blockAndHouseNumber) {
        ReportEntity report = new ReportEntity();
        report.setId(id);
        report.setPrefecture(prefecture);
        report.setMunicipality(municipality);
        report.setTownArea(townArea);
        report.setBlockAndHouseNumber(blockAndHouseNumber);
        return report;
    }
}
