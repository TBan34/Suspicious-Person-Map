package suspiciouspersonmap.exception;

import org.apache.commons.lang3.StringUtils;

/**
 * Geocoding 処理の失敗内容と、実際に使用した住所候補を保持する例外。
 */
public class GeocodingException extends RuntimeException {

    private final String address;

    /**
     * 原因例外を保持せず、失敗内容と住所候補を持つ Geocoding 例外を生成する。
     *
     * @param message 失敗内容を示すメッセージ
     * @param address Geocoding に使用した住所候補
     */
    public GeocodingException(String message, String address) {
        super(message);
        this.address = address;
    }

    /**
     * 原因例外、失敗内容、住所候補を持つ Geocoding 例外を生成する。
     *
     * @param message 失敗内容を示すメッセージ
     * @param address Geocoding に使用した住所候補
     * @param cause Geocoding 処理中に発生した原因例外
     */
    public GeocodingException(String message, String address, Throwable cause) {
        super(message, cause);
        this.address = address;
    }

    /**
     * APIが返したステータスを例外メッセージに含め、エラーの詳細があれば追記する。
     * 呼び出し元の GeocodeService がAPIキーを伏せ、改行や連続する空白を空白1文字にまとめてから渡す。
     *
     * @param status API応答の {@code status}
     * @param errorMessage API応答の {@code error_message}。省略時は空文字
     * @param address エラーが発生したリクエストでAPIに送った住所
     * @return {@code getMessage()} でエラー内容を、{@code getAddress()} でAPIに送った住所を取得できる例外
     */
    public static GeocodingException createApiErrorException(String status, String errorMessage, String address) {
        String message = "Geocoding APIがエラーを返しました。status=" + status;
        if (StringUtils.isNotBlank(errorMessage)) {
            message += ", error_message=" + errorMessage;
        }
        return new GeocodingException(message, address);
    }

    /**
     * Geocoding に使用した住所候補を取得する。
     *
     * @return Geocoding に使用した住所候補
     */
    public String getAddress() {
        return address;
    }
}
