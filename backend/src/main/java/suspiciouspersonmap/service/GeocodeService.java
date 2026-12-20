package suspiciouspersonmap.service;

import suspiciouspersonmap.exception.GeocodingException;
import suspiciouspersonmap.model.GeoPoint;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Google MapsのGeocoding APIを使用し、座標情報を取得する。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GeocodeService {

    // Geocoding APIのリクエスト送信先。
    private static final String GEOCODING_API_URL = "https://maps.googleapis.com/maps/api/geocode/json";
    // APIが検索結果を返し、座標の採用判定へ進める状態。
    private static final String STATUS_OK = "OK";
    // APIが住所を特定できず、次の住所候補を試す状態。
    private static final String STATUS_ZERO_RESULTS = "ZERO_RESULTS";

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final GeocodingAddressCandidateGenerator addressCandidateGenerator;

    @Value("${google.api.key}")
    private String apiKey;

    /**
     * 必須住所部分を維持した候補で Geocoding API を呼び出し、座標情報を取得する。
     *
     * @param prefecture 都道府県
     * @param municipality 市区町村
     * @param townArea 町域・丁目
     * @param blockAndHouseNumber 番地・号の任意情報
     * @return 採用条件を満たした住所候補の座標情報
     */
    public GeoPoint getLatLng(
            String prefecture,
            String municipality,
            String townArea,
            String blockAndHouseNumber) {
        List<String> addressCandidates = addressCandidateGenerator.generate(
            prefecture,
            municipality,
            townArea,
            blockAndHouseNumber
        );

        // 詳細な住所から順に検索し、座標を取得できた住所候補を記録する。
        for (String addressCandidate : addressCandidates) {
            log.debug("Geocoding APIを呼び出します。address={}", addressCandidate);
            GeoPoint point = callGeocodingApi(addressCandidate);
            if (point != null) {
                log.info("Geocodingで座標を取得しました。address={}", addressCandidate);
                return point;
            }
        }

        String mostDetailedAddress = addressCandidates.get(0);
        throw new GeocodingException(
            "入力された住所の範囲では有効な位置情報を取得できませんでした",
            mostDetailedAddress
        );
    }

    /**
     * 指定された住所で Geocoding API を呼び出し、採用条件を満たす最初の座標を返す。
     *
     * @param address Geocoding API に渡す住所
     * @return 採用した座標情報。次の住所候補を試す場合は null
     * @throws GeocodingException APIエラーまたは通信・応答処理の失敗で検索を中止する場合
     */
    private GeoPoint callGeocodingApi(String address) {
        try {
            URI uri = UriComponentsBuilder
                .fromUriString(GEOCODING_API_URL)
                .queryParam("address", address)
                .queryParam("language", "ja")
                .queryParam("region", "jp")
                .queryParam("key", apiKey)
                .build()
                .encode(StandardCharsets.UTF_8)
                .toUri();

            // Geocoding API実行
            String response = restTemplate.getForObject(uri, String.class);
            JsonNode jsonNode = objectMapper.readTree(response);

            // 検索結果がない場合は住所を短縮し、API自体の異常では検索を中止する。
            String status = jsonNode.get("status").asText();
            if (STATUS_ZERO_RESULTS.equals(status)) {
                log.debug("Geocodingの検索結果がありません。status={}, address={}", status, address);
                return null;
            }
            if (!STATUS_OK.equals(status)) {
                throw GeocodingException.createApiErrorException(
                    redactApiKey(status),
                    redactApiKey(jsonNode.path("error_message").asText("")),
                    address
                );
            }

            JsonNode results = jsonNode.get("results");

            for (JsonNode result : results) {
                // 曖昧な情報の場合、次の取得結果へ
                if (result.path("partial_match").asBoolean()) {
                    continue;
                }

                // 道路情報の場合、次の取得結果へ
                boolean hasRoute = false;
                for (JsonNode type : result.path("types")) {
                    if (StringUtils.equals("route", type.asText())) {
                        hasRoute = true;
                    }
                }
                if (hasRoute) {
                    continue;
                }

                if (result.has("geometry")) {
                    JsonNode location = result.get("geometry").get("location");
                    double lat = location.get("lat").asDouble();
                    double lng = location.get("lng").asDouble();
                    return new GeoPoint(lat, lng);
                }
            }

            return null;

        } catch (GeocodingException e) {
            // APIの診断情報を保持したまま、登録処理のERRORログへ引き継ぐ。
            throw e;
        } catch (RestClientException e) {
            // RestClientExceptionのメッセージにはAPIキー付きURIが含まれる可能性があるため、原因例外を連結しない。
            throw new GeocodingException(
                "RestTemplateの通信エラーが発生しました。exceptionType="
                    + e.getClass().getSimpleName(),
                address
            );
        } catch (Exception e) {
            throw new GeocodingException("Geocoding APIの呼び出しに失敗しました", address, e);
        }
    }

    /**
     * APIキーの実値を [redacted] に置き換え、改行や連続した空白を空白1文字にまとめる。
     *
     * @param value APIが返したステータスまたはエラーの詳細
     * @return APIキーを伏せた1行の文字列
     */
    private String redactApiKey(String value) {
        return StringUtils.normalizeSpace(StringUtils.replace(value, apiKey, "[redacted]"));
    }
}
