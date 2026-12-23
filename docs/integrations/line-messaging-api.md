# LINE Messaging API 連携

## 目的

LINE 公式アカウントで受信した不審者情報を Webhook 経由でバックエンドへ取り込み、メッセージを解析してデータベースへ保存する。

この文書は、署名検証を含む現在の実装、接続検証で使用した経路、ローカル接続手順を記載する。接続時の問題の切り分けは [`../operations/troubleshooting.md`](../operations/troubleshooting.md) を参照する。

## 実装と接続検証で使用した経路

```mermaid
flowchart LR
    line[LINE Platform] -->|HTTPS Webhook| ngrok[ngrok]
    ngrok -->|localhost:8080| backend[Spring Boot]
    backend --> webhookService[LineWebhookService]
    webhookService -->|別スレッド| service[ReportService]
    webhookService -->|登録結果| replyService[LineReplyService]
    replyService -->|応答メッセージAPI| line
    service --> geocoding[Google Geocoding API]
    service --> db[(H2 / PostgreSQL)]
    frontend[React :5173] -->|GET /api/reports| backend
```

| 項目                   | 現在の実装                                      |
| ---------------------- | ----------------------------------------------- |
| Webhook URL            | `POST /line/callback`                           |
| HTTP 受信              | `LineController`                                |
| Webhook 署名検証       | `LineWebhookSignatureVerifier`                  |
| Webhook JSON の解析    | Jackson の `JsonNode`                           |
| 非同期受付・イベント処理 | `LineWebhookService`                          |
| メッセージ解析・保存   | `ReportService`                                 |
| 登録結果のLINE返信     | `LineReplyService`                              |
| 接続検証で使用した経路 | ngrok から Spring Boot の `8080` 番ポートへ転送 |

Controller は Webhook の HTTP 入出力、署名検証の呼び出し、JSON解析とイベントの取り出しを担当し、`LineWebhookService`へ処理を引き渡す。`LineWebhookService` はイベントを別スレッドで順に処理し、各イベントからユーザー ID、メッセージ本文、イベントの`timestamp`（UTCの1970年1月1日を起点とするUnix時間のミリ秒値）を抽出して `ReportService` へ渡す。ユーザー IDまたは本文がnull・空文字のイベントは処理しない。`timestamp`自体にタイムゾーンは含まれないため、日時解析では`Asia/Tokyo`を明示して日本標準時へ変換する。解析は`service.parsing`配下のコンポーネントが担当し、`ReportService`は解析、Geocoding、データベース保存を調整する。

## メッセージ解析

一次情報の文章を解析する。項目名を使った旧形式は受け付けない。新しい外部サービスや依存ライブラリは使用していない。

- `ReportTextParser`: 日時・住所・概要の抽出とタグ分類を調整する。
- `ReportTextDateTimeParser`: 厳密な日付検証、令和年変換、省略年補完、未来日時の拒否。
- `ReportTextAddressParser`: 福岡市内の住所と概要の境界を抽出する。
- `ReportTextUtils`: 判定用NFKC正規化と原文の境界対応、概要の段落整理、HTML文字参照の拒否。
- `ReportTagClassifier`: 明示された行為の分類、重複抑制、件数検証。

### 日時・住所・概要

日時には午前・午後と数値時刻を必要とし、`午後1時半`、`ころ／頃`、令和年、全角数字に対応する。午前0時は00:00、午後0時は12:00とする。午前・午後の時部分は0〜11を受け付ける。日付を月末へ丸める補正はしない。

年省略時はイベント時刻を日本時間へ変換し、その日以前で最も近い実在する年月日を選ぶ。例えば2026年3月1日に受信した`2月29日`は2024年2月29日となる。年月日選択後の時刻が未来なら拒否し、前年へ遡り直さない。明記された年は変更しない。イベント時刻の欠落・型不正・範囲外は日時不正とし、サーバー時計で補完しない。

住所は福岡市の7行政区を対象とし、省略された`福岡県`・`福岡市`を補完する。町域は必須、番地は任意。`福岡南区`等の誤記や駅名からの町域推測は補正しない。丁目・番地の漢数字だけを数値変換し、地名の`五十川`や`一番町`は保持する。

概要から先頭の日時・住所・一般的な路上等の導入部を除き、施設・駅・公園・マンション・駐車場・車内等は固有名の有無を問わず接続表現とともに残す。人物特徴や被害者の行動も保持する。判定用文字列はNFKC正規化するが、保存する概要は原文表記を保ち、段落区切りだけを一つの空白にする。

### タグ

正規タグは次の24種類。重複整理後に最大3種類とし、4種類以上の場合はその不審者情報の登録を拒否する。先頭3件への切り詰めはしない。

```text
殺人、強盗、窃盗、暴行、身体接触、身体接触未遂、つきまとい、追いかけ、
不審な声かけ、威嚇、わいせつな言動、痴漢、盗撮、露出、刃物所持、撮影行為、
のぞき、住居侵入、不審な訪問、通行妨害、不審な接近、凝視、徘徊、大声・奇声
```

分類は人物の属性ではなく、不審者側に明記された行動を対象にする。被害者の抵抗や、発言だけで要求された行為を、不審者が実行した行為として数えない。同じ行為では盗撮／撮影行為、痴漢／身体接触、追いかけ／つきまとい等の重複を抑える。肩を叩いて声をかける場合は身体接触＋不審な声かけとする。大声・奇声は相手不明の叫びにも用いるが、同じ発声が明確な脅し・暴言なら威嚇を優先する。

`刺す`と`刺される`は暴行として扱う。刃物名から次の句点（`。`）までに所持・提示・使用を示す表現があれば、刃物所持を付ける。

脅しや暴言、怒鳴る行為に加え、相手を威圧する強い命令を威嚇として扱う。強い命令は、かぎ括弧内で区切られた「そこをどけ」「さっさと退け」「黙れ」「失せろ」などを対象とする。「どいてください」のような通常の依頼は声かけの条件に従う。肩を押すなど別の行為が伴う場合は、その行為も個別に判定する。

相手の身体や部位を触りたいという発言は、部位にかかわらずわいせつな言動として扱う。「体を触りたい」「腕触りたい」など、部位名の後の「を」が省略された発言も対象とする。判定にはあらかじめ定義した身体・部位名を使い、かぎ括弧や「～と言われる」などから発言を識別する。

威嚇やわいせつな言動の判定には、引用された発言と、それに続く「と怒鳴られた」などの説明を使う。威嚇やわいせつな言動に当たる発言には、該当する具体的なタグを付ける。不審な声かけは、別に通常の声かけが明記された場合に付ける。

`体`または`身体`を触られる事案は痴漢とする。腕・手・肩などへの接触で、性的または攻撃的な接触と明記されていない場合は身体接触とする。`肩を押される`、`身体を押される`、`脚を触られる`もこの身体接触に含める。性的な発言を同時に含む場合は、別の行為としてわいせつな言動も付与する。

身体全体または身体の部位を相手に見せる行為は、部位にかかわらず露出とする。「腹部を見せられる」「腕を見せられる」「背中を見せつける」などが該当する。判定には、わいせつな言動の判定と共通の身体・部位名を使う。別に通常の声かけがあれば、不審な声かけも付ける。

### 拒否とログ

日時・住所・概要は必須。日付期間・時間範囲・複数日時は未対応として拒否し、`夕方ころ`等は日時不正とする。HTML文字参照は自動デコードせず、その項目の不正として拒否する。

| エラーコード | 内容 |
| --- | --- |
| `INVALID_DATETIME` | 日時欠落、不存在日、曖昧時刻、未来、イベント時刻不正等 |
| `UNSUPPORTED_DATETIME` | 期間、時間範囲、複数日時 |
| `INVALID_ADDRESS` | 住所欠落、誤記、境界を確定できない等 |
| `INVALID_DESCRIPTION` | 概要が空、概要内のHTML文字参照等 |
| `UNCLASSIFIABLE_TAG` | 判定可能なタグなし |
| `TOO_MANY_TAGS` | 重複整理後に4種類以上 |

解析失敗時はGeocoding・DB保存を行わない。イベント時刻の欠落・JSON型不正・`Long`範囲外は`LineWebhookService`で検証し、それ以外の解析失敗は`ReportService`で処理する。エラーを検出した側で処理段階・エラー種別・項目・アプリケーション定義の原因をERRORレベルで1回だけ記録し、上位層では重複記録しない。Webhook本文、署名、LINEユーザーID、入力値を埋め込んだ例外メッセージは記録しない。JSON構文エラーも入力断片を含み得る例外をログへ渡さない。

ログは標準出力に加え、`test` Profileを除いてレベル別ファイルへ保存する。保存先・ローテーション・保持設定は [`../operations/logging.md`](../operations/logging.md) を参照する。登録失敗時は後述のLINEエラー返信を試みる。時間範囲の開始時刻採用、複数日時の分割登録は未実装。

## Webhookの非同期受付

1. `LineController`が未加工本文の署名を検証し、JSONを解析する。
2. イベント配列を`LineWebhookService`へ引き渡し、タスクの受付後、登録・返信の完了を待たずに`OK`のHTTP 200を返す。
3. 別スレッドで登録処理を実行する。別々のWebhookは並行して処理できる。
4. 対象イベントごとに、登録トランザクションの外で登録結果のLINE返信を試みる。

`LineWebhookService`は、Spring Bootが自動構成する`applicationTaskExecutor`へWebhook一つを一つのタスクとして渡す。Java 17ではスレッドプールで実行され、このアプリケーション独自のスレッド数や待ち行列の上限は設定していない。実行基盤の詳細は[Spring Bootの公式説明](https://docs.spring.io/spring-boot/3.5/reference/features/task-execution-and-scheduling.html)を参照する。

HTTP 200は処理の受付を表し、登録や返信の成功を表さない。受付後の登録・返信が失敗しても、WebhookのHTTP応答は変更しない。空のイベント配列では`None`の200を返す。署名不正は400、不正JSONは500とし、タスクを登録しない。実行基盤がタスクを拒否した場合も500を返し、`stage=webhook_task_submission`のERRORログへ例外クラス名だけを記録する。

LINEはWebhookへのHTTP応答が2秒以内に返らない場合を`request_timeout`としている。非同期化によって登録・返信の待ち時間をHTTP応答から切り離すが、ネットワークなどを含む応答時間を保証するものではない。[LINEの公式説明](https://developers.line.biz/ja/docs/messaging-api/check-webhook-error-statistics/)を参照する。

タスクはアプリケーションのメモリ上で管理し、永続化・再起動後の復元は行わない。受付後にプロセスが異常終了すると、待機中・処理中のタスクが失われる場合がある。また、イベントIDによる重複排除は未実装のため、同じイベントを再受信すると重複登録され得る。

## 同一Webhook内の複数イベント

`LineWebhookService`は、同じWebhookの`events`配列を順番に処理する。登録対象は各イベントのテキスト1件ずつであり、一つのテキストから複数の事案を分割登録する機能ではない。

- ユーザーIDまたは本文がnull・空文字のイベントは無視し、次のイベントへ進む。
- イベント時刻の検証、解析、Geocoding、DB保存で失敗しても、後続イベントを処理する。
- `ReportService`のトランザクションはイベントごとに完了する。他のイベントの失敗によって成功分を取り消さず、DB保存失敗後も別のトランザクションで次のイベントを処理する。
- `LineWebhookService`は`ReportService`のトランザクションの外側で登録失敗を捕捉する。記録済みの`ReportException`は再記録せず、それ以外の例外（トランザクション境界の例外など）は処理段階と例外クラス名だけをERRORログへ記録する。
- 各イベントの`replyToken`で登録結果を返信する。返信APIの失敗や応答トークン欠落は`stage=line_reply`へ記録し、後続イベントを処理する。成功返信が失敗しても登録は取り消さず、エラー返信も追加しない。

複数イベントの保存・失敗後の継続・成功分の保持・返信は、`LineWebhookProcessingTest`で実際のSpringトランザクションとインメモリH2を使用して検証する。外部GeocodingとLINE返信APIの通信境界を差し替え、実際のスレッドプールで処理する。返信が登録トランザクションの外で行われることに加え、登録待機中もHTTP 200が返ることと、別Webhookを並行して保存できることを確認する。

## LINEでの登録結果の返信

`LineWebhookService`は、DBのコミットが完了して`ReportService.registerReport()`から不審者情報のIDを受け取ると、そのIDを`reportId`としてINFOログに記録してから成功返信を依頼する。返信に失敗しても登録成功の記録は残る。

イベント時刻の検証、入力検証、メッセージ解析、Geocoding、Entity生成、DB保存、コミットのいずれかで例外を捕捉した場合は、登録成功のログを出力せずにエラー返信を依頼する。ユーザーIDまたは本文がnull・空文字の対象外イベントには返信しない。

| 登録結果 | `LineReplyService`のメソッド | 返信文言 |
| --- | --- | --- |
| 成功 | `replyRegistrationSuccess(replyToken)` | 不審者情報の登録に成功しました。 |
| 失敗 | `replyRegistrationError(replyToken)` | エラーが発生したため、不審者情報を登録できませんでした。 |

応答トークンは原則としてWebhook受信後1分以内に使用する必要がある。待ち行列や同じWebhook内の先行イベントの処理も、この時間を消費する。非同期化によってトークンの期限が延びるわけではなく、期限切れなどで返信できなかった場合は`stage=line_reply`へ記録する。[LINE公式仕様](https://developers.line.biz/ja/reference/messaging-api/nojs/#send-reply-message)を参照する。

通信には既存依存関係の`RestTemplate`を使用する。送信先は`POST https://api.line.me/v2/bot/message/reply`で、`Authorization: Bearer {channel access token}`と`Content-Type: application/json`を付ける。JSON本文には`replyToken`と、固定文言を持つテキストメッセージ1件の`messages`配列を設定する。[LINE公式仕様](https://developers.line.biz/ja/reference/messaging-api/nojs/#send-reply-message)を参照する。

| 項目 | 通信部品の動作 |
| --- | --- |
| 生成時の引数 | `RestTemplateBuilder`とチャネルアクセストークン。トークンがnull・空文字・空白のみなら、値を含まない例外で拒否する |
| HTTPクライアント | LINE返信用の`RestTemplate`を生成する |
| タイムアウト | 接続3秒、応答読み取り5秒 |
| リダイレクト・再試行 | リダイレクトを追跡せず、この部品で自動再試行しない |
| 返信対象 | 渡された`replyToken`で指定する。個人・グループによる送信制限は設けない |
| 成功時 | HTTP 200番台を受け取ったら`true`を返す。利用者の既読・受信を保証する戻り値ではない |
| 応答トークン欠落時 | null・空文字・空白のみならHTTP送信せず、理由をERRORログへ記録して`false`を返す |
| 通信失敗時 | HTTPエラー、タイムアウト、通信切断などを記録して`false`を返す。ログは処理段階、HTTPステータス（取得できる場合）、例外クラス名に限定する |

アクセストークン、応答トークン、HTTP応答本文、元の例外メッセージ・原因・スタックトレースはログへ出さない。送信本文の内部型は値を含まない`toString()`を持ち、`RestTemplate`のDEBUGログにも応答トークンが出ないようにする。

`LineReplyService`はSpring Beanとして登録し、`line.bot.channelAccessToken`を起動時に読み込む。チャネルシークレットは受信署名検証、チャネルアクセストークンは返信API認証に使用する。アクセストークンの種類はこの実装では限定しない。

| Profile | アクセストークンの設定元 |
| --- | --- |
| `local-h2` / `local-postgres` | `LINE_CHANNEL_ACCESS_TOKEN`を優先し、未指定時は既存のGit管理外ファイルの`local.line.channel-access-token`を参照する |
| `prod` | 環境変数`LINE_CHANNEL_ACCESS_TOKEN`から取得する |
| `test` | Git管理するテスト専用のダミー値を使用する |

ローカル実値の配置とignore確認は[セットアップ手順](../development/setup.md#2-ローカル設定を作成する)、設定キーと環境変数の対応表は[共通設定](../development/database.md#ローカル共通設定)を参照する。実値は文書・ソース・ログへ出力しない。

`LineReplyServiceTest`では、実際の`RestTemplate`の送受信境界を`MockRestServiceServer`で差し替え、認証ヘッダー・固定文言のJSON・HTTPエラー・通信例外・欠落トークン・ログを検証する。タイムアウトは例外を再現して扱いを検証しており、実ネットワークの待ち時間やLINE実環境との疎通は未検証である。

## ローカル接続手順

通常のWebhook確認では `local-h2` Profileを使用する。H2はSpring Bootプロセス内で動作するため、PostgreSQLコンテナの起動は不要である。

1. Spring Boot を `local-h2` Profileで `localhost:8080` に起動する。
2. ngrok で `8080` 番ポートを公開する。
3. LINE Developers に ngrok の HTTPS URL を設定する。

起動前に[セットアップ手順](../development/setup.md#2-ローカル設定を作成する)のチャネルアクセストークンを設定する。正常な文章を送信してDB保存と成功返信を確認し、次に既存仕様で解析を拒否する文章（不存在日を含む文章など）を送信して、固定文言のエラー返信、DB未登録、WebhookへのHTTP 200を確認する。グループ投稿でも返信先は投稿されたトークとなる。実LINE環境での確認は自動テストには含めない。

```bash
cd backend
SPRING_PROFILES_ACTIVE=local-h2 ./mvnw spring-boot:run
```

Entity、Repository、DB制約などを変更した場合はPostgreSQLコンテナを起動し、同じ経路を `local-postgres` Profileでも確認する。

```bash
cd backend
SPRING_PROFILES_ACTIVE=local-postgres ./mvnw spring-boot:run
```

データベースとDockerコンテナの詳細は [`../development/database.md`](../development/database.md) を参照する。

別のターミナルで ngrok を起動する。

```bash
ngrok http 8080
```

LINE Developers の Webhook URL には、ngrok が発行したホスト名とバックエンドのパスを組み合わせて設定する。

```text
https://YOUR_NGROK_HOST/line/callback
```

ngrok の転送先は React の `5173` 番ポートではない。React は画面表示と REST API の呼び出しを担当し、LINE Platform からの Webhook は Spring Boot が直接受信する。

## LINE Bot SDK から明示的な Controller へ変更した経緯

開発当初は、LINE Bot SDK の `@LineMessageHandler` と `@EventMapping` を使った自動受付を試した。しかし、当時の環境では想定していた `/callback` のマッピングを確認できず、依存関係や自動設定も含めた原因の切り分けが難しかった。

このため、Webhook の入口と処理経路を明確にする目的で、アプリケーション側に Controller を明示する構成へ変更した。現在の `LineController` は、クラス単位の `/line` とメソッド単位の `/callback` を組み合わせているため、実際の受信先は `POST /line/callback` になる。

```java
@RestController
@RequestMapping("/line")
public class LineController {

    @PostMapping("/callback")
    public ResponseEntity<String> callback(
            @RequestBody String body,
            @RequestHeader(value = "X-Line-Signature", required = false) String signature) {
        // 未解析の本文で署名を検証してから Webhook を処理する
    }
}
```

現在の処理経路は次のとおりである。

```text
POST /line/callback
    ↓
X-Line-Signature と未解析の本文を検証
    ↓
Jackson の JsonNode で JSON を解析
    ↓
LineWebhookService へタスクを引き渡し、完了を待たずHTTP 200を応答
    ↓ 別スレッド
LineWebhookService でイベント項目を取得・検証
    ↓
ReportService でメッセージを解析
    ↓
Geocoding
    ↓
データベースへ保存・コミット
    ↓
LineWebhookService から LineReplyService を呼び出して登録成功を返信
```

明示的な Controller にしたことで、URL のマッピング、署名検証、JSON の解析箇所をアプリケーションコード上で確認できる。署名検証は、受信した本文を解析・整形する前に実行する。

`pom.xml` は LINE Bot SDK 全体の Spring Boot 連携ではなく、署名検証に必要な `line-bot-parser` だけへ依存する。Webhook の受付と JSON 解析は、引き続き明示的な Controller と Jackson が担当する。

## Webhook 署名検証

`LineWebhookSignatureVerifier` は、設定されたチャネルシークレット、未解析のリクエスト本文、`X-Line-Signature` を LINE Bot SDK の検証処理へ渡す。署名がない、Base64 として不正、または計算結果と一致しない場合、Controller は `400 Bad Request` を返し、JSON 解析と保存処理を実行しない。

実装と運用では、次を守る。

- チャネルシークレットは `line.bot.channelSecret` として外部設定し、リポジトリへ保存しない
- 署名、リクエスト本文、LINE ユーザー ID をログへ出力しない
- 受信したリクエスト本文を解析・整形する前に署名を検証する
- 正常な署名、署名なし、不正署名、本文改ざんを自動テストで確認する

公式仕様は [Verify webhook signature](https://developers.line.biz/en/docs/messaging-api/verify-webhook-signature/) を参照する。

## 関連ファイル

- [`../../backend/src/main/java/suspiciouspersonmap/controller/LineController.java`](../../backend/src/main/java/suspiciouspersonmap/controller/LineController.java)
- [`../../backend/src/main/java/suspiciouspersonmap/service/LineWebhookSignatureVerifier.java`](../../backend/src/main/java/suspiciouspersonmap/service/LineWebhookSignatureVerifier.java)
- [`../../backend/src/main/java/suspiciouspersonmap/service/LineWebhookService.java`](../../backend/src/main/java/suspiciouspersonmap/service/LineWebhookService.java)
- [`../../backend/src/main/java/suspiciouspersonmap/service/LineReplyService.java`](../../backend/src/main/java/suspiciouspersonmap/service/LineReplyService.java)
- [`../../backend/src/main/java/suspiciouspersonmap/service/ReportService.java`](../../backend/src/main/java/suspiciouspersonmap/service/ReportService.java)
- [`../../backend/pom.xml`](../../backend/pom.xml)
- [`../security/security-and-privacy.md`](../security/security-and-privacy.md)
- [`../operations/troubleshooting.md`](../operations/troubleshooting.md)
