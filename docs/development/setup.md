# ローカル開発環境のセットアップ

## 目的

新しい開発環境で、不審者情報マップのバックエンドとフロントエンドを起動するまでの手順を示す。

画面、REST API、LINE Webhook のローカル動作確認には、Docker で起動した PostgreSQL を使用する。ngrok は LINE Webhook を確認するときだけ使用する。

設定ファイルの Git 管理区分と認証情報の扱いは [`configuration-management.md`](configuration-management.md)、各データベース Profile の詳細は [`database.md`](database.md) を参照する。

## 1. 必要なソフトウェアと外部サービス

### 通常のローカル起動に必要なもの

| 項目                 | 要件・用途                                                             |
| -------------------- | ---------------------------------------------------------------------- |
| Java                 | Java 17。バックエンドのビルドと起動に使用する                          |
| Node.js              | 20.19 以上または 22.12 以上。Vite 7 の要件を満たすバージョンを使用する |
| npm                  | `frontend/package-lock.json` に基づく依存関係のインストールに使用する  |
| PostgreSQL 15 と Docker | ローカルの不審者情報を保存し、画面や API で確認する |
| Google Maps Platform | Maps JavaScript API と Geocoding API を有効化した API キーを用意する   |
| LINE 公式アカウント  | チャネルシークレットと、返信API用のチャネルアクセストークンを用意する |

Maps JavaScript API と Geocoding API には、用途に合った制限を設定した別々の API キーを使用することを推奨する。フロントエンド用のキーはブラウザへ配信されるため、HTTP リファラーと利用可能な API を制限する。詳しくは [`../integrations/google-maps.md`](../integrations/google-maps.md) を参照する。

### 確認内容に応じて必要なもの

| 項目                    | 必要になる場合                                                |
| ----------------------- | ------------------------------------------------------------- |
| ngrok                   | ローカルのバックエンドを LINE Platform から到達可能にする場合 |

## 2. ローカル設定を作成する

認証情報の実値は、次の Git 管理対象外ファイルだけに記載する。

- バックエンド: `backend/config/application-local-secrets.properties`
- フロントエンド: `frontend/.env.development`

リポジトリルートで次を実行し、両方が ignore 対象であることを確認してから実値を入力する。

```bash
git check-ignore -v backend/config/application-local-secrets.properties
git check-ignore -v frontend/.env.development
```

### バックエンド

`backend/config/application-local-secrets.properties` を作成し、次の項目を設定する。`backend/config/` がない場合は先に作成する。

```properties
local.google.geocoding-api-key=YOUR_GOOGLE_GEOCODING_API_KEY
local.line.channel-secret=YOUR_LINE_CHANNEL_SECRET
local.line.channel-access-token=YOUR_LINE_CHANNEL_ACCESS_TOKEN
local.cors.allowed-origins=http://localhost:5173

local.postgres.datasource.url=jdbc:postgresql://localhost:5432/personal_develop_db
local.postgres.datasource.username=YOUR_DATABASE_USER
local.postgres.datasource.password=YOUR_DATABASE_PASSWORD
```

`local.postgres.datasource.*` の3項目は、ローカル PostgreSQL の接続情報と一致させる。

ローカル Profile はこのファイルを Spring Boot 起動時に読み込む。同じ項目を環境変数で指定した場合は環境変数が優先される。対応する環境変数と Profile ごとの設定は [`database.md`](database.md) を参照する。

LINEのチャネルシークレットはWebhookの署名検証、チャネルアクセストークンは登録結果を返信する際のAPI認証に使用する。両方とも必須であり、アクセストークンが未設定・空の場合は起動できない。対象のMessaging APIチャネルで発行した値を使用し、Git管理対象ファイルやログには記載しない。実際の返信確認は[LINE連携手順](../integrations/line-messaging-api.md#ローカル接続手順)を参照する。

### フロントエンド

`frontend/.env.development` を作成し、次の項目を設定する。

```dotenv
VITE_API_BASE_URL=http://localhost:8080
VITE_GOOGLE_MAPS_API_KEY=YOUR_GOOGLE_MAPS_JAVASCRIPT_API_KEY
```

Vite はこれらの値を開発サーバーの起動時とビルド時に読み込む。値を変更した場合は開発サーバーを再起動する。`VITE_` で始まる値はブラウザへ配信されるため、秘密情報の保管先として使用しない。

## 3. 依存関係を準備する

フロントエンドの依存関係をロックファイルどおりにインストールする。

```bash
cd frontend
npm ci
```

バックエンドは Maven Wrapper を使用するため、Maven を別途インストールする必要はない。初回のビルドまたは起動時に必要な依存関係がダウンロードされる。

## 4. データベースを準備する

Docker を起動し、[ローカル PostgreSQL の起動手順](database.md#local-postgres)に従ってコンテナの状態を確認する。停止中ならコンテナを起動し、`pg_isready` で接続を受け付けていることを確認する。

このリポジトリには Docker Compose 定義がない。新しい環境では、接続設定に合わせて PostgreSQL 15 のコンテナとデータベースを用意する。

## 5. バックエンドを起動する

ローカルの動作確認では `local-postgres` Profile を明示する。

```bash
cd backend
SPRING_PROFILES_ACTIVE=local-postgres ./mvnw spring-boot:run
```

標準設定では `http://localhost:8080` で起動する。別のターミナルから次の API を呼び出し、JSON の配列が返ることを確認できる。

```bash
curl http://localhost:8080/api/reports
```

`prod` Profile は本番RDS向けの設定であり、ローカル開発では使用しない。Liquibase変更履歴と実行設定の現状は [`database.md`](database.md#現在のスキーマ管理) を参照する。

この手順で起動すると、標準出力に加えて `backend/logs/` にレベル別のログファイルが作成される。保存先の変更、圧縮・保持設定、確認方法は [`../operations/logging.md`](../operations/logging.md) を参照する。

## 6. フロントエンドを起動する

バックエンドを起動したまま、別のターミナルで実行する。

```bash
cd frontend
npm run dev
```

ブラウザで `http://localhost:5173` を開く。フロントエンドは `VITE_API_BASE_URL` に設定したバックエンドの REST API へ接続する。

## 7. LINE Webhook を確認する

この手順は、LINE Platform からローカル環境への Webhook と不審者情報の登録を確認する場合だけ実施する。

1. `local-postgres` Profile でバックエンドを起動する。
2. 別のターミナルで ngrok を起動する。
3. LINE Developers の Webhook URL に ngrok の HTTPS URL と `/line/callback` を設定する。

```bash
ngrok http 8080
```

```text
https://YOUR_PUBLIC_HOST/line/callback
```

公開するのは React の `5173` 番ポートではなく、Webhook を受信する Spring Boot の `8080` 番ポートである。

動作確認では、LINEから一次情報の自然文を送信できる。次はテスト用の例であり、実際の事案ではない。

```text
2025年1月1日午後6時30分ころ、福岡市中央区天神1丁目1番付近の路上で、通行人が見知らぬ男から「何年生？」と声をかけられる事案が発生しました。
```

日時・住所・概要は必須で、発生日時はWebhookイベント時刻以前とする。対応する文章の範囲と拒否条件、署名検証、Webhook の処理経路、LINE Developers 側の設定については [`../integrations/line-messaging-api.md`](../integrations/line-messaging-api.md) を参照する。

## 8. 変更を検証する

フロントエンドを変更した場合は、次を実行する。

```bash
cd frontend
npm run lint
npm run build
```

バックエンドを変更した場合は、次を実行する。

```bash
cd backend
./mvnw test
```

起動や外部連携で問題が発生した場合は [`../operations/troubleshooting.md`](../operations/troubleshooting.md) を参照する。
