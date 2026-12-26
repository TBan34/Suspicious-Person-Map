# トラブルシューティング

## 目的

ローカル開発や外部サービスとの連携で問題が発生したときに、原因を切り分けるための確認順序と対処方法をまとめる。

この文書には、開発時に確認した事象と、現在の実装から判定できるエラー状態を記載する。各サービス固有の設定や仕様は関連する連携文書を参照する。

## 基本的な確認順序

エラーメッセージだけで原因を決めず、リクエストの送信元から依存先まで順に状態を確認する。

1. リクエスト先の URL、パス、ポートが正しいか確認する。
2. リクエストを受け取るアプリケーションが起動しているか確認する。
3. データベースなど、アプリケーションの依存サービスが起動しているか確認する。
4. 各サービスのログから、リクエストがどこまで到達したか確認する。
5. 設定を変更した場合は、対象サービスを再起動して再度確認する。

認証情報、Webhook のリクエスト本文、署名、LINE ユーザー ID はログや共有資料へ出力しない。住所、座標、発生日時、タグ、概要は公開対象の不審者情報であり、調査に必要な場合はログや共有資料で扱ってよい。

## ローカルの画面で不審者情報が 0 件になる

1. [PostgreSQL の起動状況](../development/database.md#local-postgres)と、Spring Boot の起動ログで有効な Profile が `local-postgres` であることを確認する。DB を後から起動しても、稼働中のバックエンドの接続先は切り替わらない。
2. 下記のコマンドで `reports` の件数を確認し、[取得 API](../development/setup.md#5-バックエンドを起動する) の配列の件数と比較する。
3. 件数が異なる場合は `LOCAL_DB_URL` と `local.postgres.datasource.url` の接続先を確認する。設定を修正した場合はバックエンドを再起動する。API が正しい件数を返したら画面を再読み込みする。

```bash
docker exec local-postgres psql -U postgres -d personal_develop_db -c 'SELECT count(*) FROM reports;'
```

## LINE Webhook

`LineController` は JSON 解析と保存処理の前に LINE Webhook の署名を検証する。署名がない、または一致しないリクエストは `400 Bad Request` で拒否する。

### 構成

ローカル環境では、LINE Platform から ngrok を経由して Spring Boot が Webhook を受信する。React の開発サーバーは Webhook の受信先ではない。

```text
LINE Platform
    ↓ HTTPS
ngrok
    ↓ localhost:8080
Spring Boot
    ↓
PostgreSQL
```

ローカルでは PostgreSQL コンテナ、Spring Boot（`local-postgres`）、ngrok の順に起動する。

### 症状別の確認方法

| 症状                                              | 想定される原因                                            | 確認方法                                                                             | 対処                                                                       |
| ------------------------------------------------- | --------------------------------------------------------- | ------------------------------------------------------------------------------------ | -------------------------------------------------------------------------- |
| LINE Developers の検証が `404 Not Found` になる   | Webhook のパスが Controller と一致していない              | ngrok のリクエスト履歴と Spring Boot のマッピングを確認する                          | Webhook URL を `https://YOUR_NGROK_HOST/line/callback` に修正する          |
| LINE Developers の検証が `502 Bad Gateway` になる | ngrok の転送先で Spring Boot が応答していない             | Spring Boot が `8080` 番ポートで起動しているか、起動時のログにエラーがないか確認する | Spring Boot が正常に起動してから ngrok を起動する                           |
| LINE Developers の検証が `400 Bad Request` になる | チャネルシークレットが対象チャネルと異なる、再発行後の値を反映していない、または本文が到達前に変更された | LINE Developers の対象チャネル、ローカル設定、プロキシの転送設定を確認する | 現在のチャネルシークレットを設定して Spring Boot を再起動し、本文を変更する処理を外す |
| Webhook がアプリケーションへ届かない              | ngrok が React の `5173` 番ポートへ転送している           | `ngrok http` の対象ポートを確認する                                                  | Webhook を受信する Spring Boot の `8080` 番ポートを公開する                |
| Spring Boot が起動しない                          | Profile未指定、ローカル実値の不足、または選択したDBへ接続できない | `SPRING_PROFILES_ACTIVE`、`config/application-local-secrets.properties`、起動ログを確認する | PostgreSQL の起動と接続先を確認し、`local-postgres` を指定する |

### 解析エラーの確認

`stage=report_message_transformation`のERRORログには`error`（種別）、`item`（項目）、`reason`（安全な原因）が出る。`item=eventTimestamp`なら発生日時の文面ではなくWebhookイベントの時刻を確認する。拒否条件は[LINE連携仕様](../integrations/line-messaging-api.md#メッセージ解析)を参照する。解析失敗時はGeocodingと保存を行わず、送信元のLINEトークへ固定文言のエラー返信を試みる。

イベントを含むWebhookのHTTP 200は非同期タスクの受付を意味し、登録や返信の完了を待たずに返る。登録エラーはその処理段階のログ、返信エラーは`stage=line_reply`のログを確認する。返信の`httpStatus=401`ではアクセストークンの設定元、`reason=missing_reply_token`では返信可能なイベントかを確認する。認証情報や応答トークンの値をログへ出力して調査しない。設定方法は[LINE連携仕様](../integrations/line-messaging-api.md#lineでの登録結果の返信)を参照する。

`stage=webhook_task_submission`とHTTP 500が出た場合は、実行基盤がタスクを受け付けていない。アプリケーションが終了処理中でないかなど、スレッドプールの状態を確認する。非同期受付の動作と制約は[LINE連携仕様](../integrations/line-messaging-api.md#webhookの非同期受付)を参照する。

ログは標準出力に加え、`test` Profileを除いてレベル別ファイルへ保存する。通常の起動手順では解析エラーを `backend/logs/error.log` で確認できる。保存先の変更、圧縮済み過去ログの確認、保持期間は [`logging.md`](logging.md) を参照する。Webhook本文・署名・ユーザーIDを追加ログで出力して調査しない。

### 切り分けのポイント

- `404` は転送先へ到達していても、URL のパスに対応する受信口がない場合に発生する。
- `502` は ngrok 自体の問題とは限らず、転送先の Spring Boot が停止または起動失敗している場合にも発生する。
- `400` は Webhook が Controller へ到達していても、署名検証に失敗した場合に発生する。署名やチャネルシークレットの実値はログや共有資料へ出力せずに設定元を確認する。
- `5173` は React、`8080` は Spring Boot の標準的なローカルポートとして、このプロジェクトでは役割を分けている。
- LINE Developers の検証、ngrok のリクエスト履歴、Spring Boot のログ、選択したデータベースの状態を送信経路に沿って確認する。

LINE Webhook の設定と現在の実装は [`../integrations/line-messaging-api.md`](../integrations/line-messaging-api.md) を参照する。

Profileの使い分け、PostgreSQLコンテナの状態確認は [`../development/database.md`](../development/database.md) を参照する。

## Google Geocoding API

### 症状別の確認方法

| 症状                                                        | 想定される原因                                                    | 確認方法                                                                                           | 対処                                                                                               |
| ----------------------------------------------------------- | ----------------------------------------------------------------- | -------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------- |
| `ZERO_RESULTS` になる                                       | 入力した住所を API が特定できない、または住所を過剰に変換している | `GeocodeService` の `DEBUG` で検索住所を確認し、後続の候補で成功した場合は `INFO` の採用住所と比較する | 必要に応じて確認用スクリプトで住所候補ごとの検索結果を比較する |
| 意図しない地点が返る                                        | 一部だけが一致している、または道路として解釈されている            | `partial_match`、`types`、`formatted_address`、`geometry.location_type` を確認する                 | 現在の実装では `partial_match=true` と `types` に `route` を含む候補を除外する                     |
| URI の生成時に `Invalid character` になる                   | 生の日本語住所をエンコード済みとして扱っている                    | `UriComponentsBuilder` の `build` と `encode` の呼び出し順を確認する                               | 生の住所を `queryParam` に渡し、`build().encode(StandardCharsets.UTF_8).toUri()` で URI を生成する |
| `REQUEST_DENIED` などの API エラーで登録が中止される | API キー、API の有効化、割り当て、リクエスト仕様などに問題がある | `error.log` の `stage=geocoding` を検索し、原因例外の `status` と、記録があれば `error_message` を確認する | ステータスに応じて API の有効化状態、キーの制限、課金設定、利用上限などを確認する |

### 切り分けのポイント

- `ZERO_RESULTS` は JSON の解析失敗ではなく、Geocoding API が住所を特定できなかった状態である。
- `status=OK` かつ結果が存在しても、アプリケーションの用途に適した地点とは限らない。
- 完全なリクエスト URI には API キーが含まれるためログへ出力しない。住所と Geocoding のレスポンスは、公開対象の不審者情報を調査する目的でログへ出力してよい。

Geocoding の設計、実装済みの候補選択、精度上の制約は [`../integrations/google-maps.md`](../integrations/google-maps.md) を参照する。

## 関連文書

- [`logging.md`](logging.md)
- [`../integrations/line-messaging-api.md`](../integrations/line-messaging-api.md)
- [`../integrations/google-maps.md`](../integrations/google-maps.md)
- [`../../README.md`](../../README.md)
