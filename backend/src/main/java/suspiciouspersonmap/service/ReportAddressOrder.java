package suspiciouspersonmap.service;

import java.util.Comparator;
import java.util.List;
import org.apache.commons.lang3.StringUtils;
import suspiciouspersonmap.entity.ReportEntity;

/** 不審者情報と、住所順に並べ替えるための値を保持する。 */
record ReportAddressOrder(
    ReportEntity report,
    String townName,
    Integer chome,
    Integer blockNumber
) {
    /**
     * 市区町村ごとに住所順で並べ、同じ住所は ID 順にする。
     *
     * @param reports 保存済みの不審者情報の一覧
     * @return 住所順に並べた不審者情報の一覧
     */
    static List<ReportEntity> sort(List<ReportEntity> reports) {
        // 丁目・番地は省略された住所を先に置き、番号がある住所を数値の昇順に並べる。
        Comparator<Integer> numberComparator = Comparator.nullsFirst(Comparator.naturalOrder());

        Comparator<ReportAddressOrder> addressComparator = Comparator
            .comparing((ReportAddressOrder address) -> address.report().getMunicipality())
            .thenComparing(ReportAddressOrder::townName)
            .thenComparing(ReportAddressOrder::chome, numberComparator)
            .thenComparing(ReportAddressOrder::blockNumber, numberComparator)
            .thenComparingLong(address -> address.report().getId());

        return reports.stream()
            .map(ReportAddressOrder::createAddressSortKey)
            .sorted(addressComparator)
            .map(ReportAddressOrder::report)
            .toList();
    }

    /**
     * 不審者情報の住所から並べ替えに使う値を取り出す。
     * 例えば「高宮2丁目 10番地」は町域名「高宮」、丁目 2、番地 10 に分ける。
     *
     * @param report 保存済みの不審者情報
     * @return 元の不審者情報と、並べ替えに使う町域名・丁目・番地をまとめたデータ
     */
    private static ReportAddressOrder createAddressSortKey(ReportEntity report) {
        // 丁目を数値順に並べるため、末尾の「丁目」の直前にある数字だけを取り出す。
        String town = report.getTownArea();
        Integer chome = null;
        if (StringUtils.endsWith(town, "丁目")) {
            String townWithNumber = StringUtils.removeEnd(town, "丁目");
            town = StringUtils.stripEnd(townWithNumber, "0123456789");
            chome = Integer.valueOf(townWithNumber.substring(town.length()));
        }

        // 「2番」と「2番地」を同じ番地として並べるため、「番」の前の数字を取り出す。
        String block = report.getBlockAndHouseNumber();
        Integer blockNumber = null;
        if (StringUtils.endsWithAny(block, "番", "番地")) {
            blockNumber = Integer.valueOf(StringUtils.substringBefore(block, "番"));
        }
        return new ReportAddressOrder(report, town, chome, blockNumber);
    }
}
