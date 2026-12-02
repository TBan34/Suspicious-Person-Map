package suspiciouspersonmap.common.constant;

/**
 * 不審者情報の登録処理で発生するエラー種別。
 */
public enum ReportErrorEnum {
    /** 必須入力が欠落している。 */
    INVALID_INPUT(Stage.INPUT_VALIDATION),
    /** 日時が欠落、不正、または未来日時。 */
    INVALID_DATETIME(Stage.REPORT_MESSAGE_TRANSFORMATION),
    /** 日時の期間や複数日時など、現在は扱わない形式。 */
    UNSUPPORTED_DATETIME(Stage.REPORT_MESSAGE_TRANSFORMATION),
    /** 住所が欠落、不正、または概要との境界を確定できない。 */
    INVALID_ADDRESS(Stage.REPORT_MESSAGE_TRANSFORMATION),
    /** 概要が欠落または不正。 */
    INVALID_DESCRIPTION(Stage.REPORT_MESSAGE_TRANSFORMATION),
    /** 合意済みの正規タグを判定できない。 */
    UNCLASSIFIABLE_TAG(Stage.REPORT_MESSAGE_TRANSFORMATION),
    /** 重複整理後のタグが保存上限を超えている。 */
    TOO_MANY_TAGS(Stage.REPORT_MESSAGE_TRANSFORMATION),
    /** Geocoding処理に失敗した。 */
    GEOCODING_FAILED(Stage.GEOCODING),
    /** データベース登録用Entityの生成に失敗した。 */
    REPORT_CREATION_FAILED(Stage.REPORT_CREATION),
    /** データベースへの保存に失敗した。 */
    DATABASE_SAVE_FAILED(Stage.DATABASE_SAVE);

    private final Stage stage;

    /**
     * エラー種別と、エラーが発生する処理段階を対応付ける。
     *
     * @param stage エラーが発生する処理段階
     */
    ReportErrorEnum(Stage stage) {
        this.stage = stage;
    }

    /**
     * エラーが発生する処理段階を取得する。
     *
     * @return エラーが発生する処理段階
     */
    public Stage getStage() {
        return stage;
    }

    /**
     * 不審者情報のエラー種別に対応する処理段階。
     */
    public enum Stage {
        /** 登録に必要な入力値を検証する段階。 */
        INPUT_VALIDATION("input_validation"),
        /** 不審者情報の文章を解析して登録項目へ変換する段階。 */
        REPORT_MESSAGE_TRANSFORMATION("report_message_transformation"),
        /** 住所から座標を取得する段階。 */
        GEOCODING("geocoding"),
        /** データベース登録用Entityを生成する段階。 */
        REPORT_CREATION("report_creation"),
        /** データベースへ保存する段階。 */
        DATABASE_SAVE("database_save");

        private final String logValue;

        /**
         * 処理段階とログ出力用の値を対応付ける。
         *
         * @param logValue ログへ出力する処理段階の値
         */
        Stage(String logValue) {
            this.logValue = logValue;
        }

        /**
         * 処理段階のログ出力用の値を取得する。
         *
         * @return ログへ出力する処理段階の値
         */
        public String getLogValue() {
            return logValue;
        }
    }
}
