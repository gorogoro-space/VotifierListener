# VotifierListener
[![Paper 1.21.11](https://img.shields.io/badge/Paper-1.21.11-brightgreen.svg)](https://fill-ui.papermc.io/projects/paper/version/1.21.11)
[![GitHub release](https://img.shields.io/github/release/gorogoro-space/VotifierListener.svg)](https://github.com/gorogoro-space/VotifierListener/releases)
[![contributions welcome](https://img.shields.io/badge/contributions-welcome-brightgreen.svg?style=flat)](https://github.com/gorogoro-space/VotifierListener/issues)
[![License: GPL v3](https://img.shields.io/badge/License-GPL%20v3-blue.svg)](https://github.com/gorogoro-space/VotifierListener/blob/main/LICENSE)

This plugin gives rewards to players who voted for the server, using NuVotifier.

投票サイトでサーバーに投票したプレイヤーに、NuVotifier を通じてプレゼント(コマンドの実行)を渡すプラグインです。

# Requirements
- Paper 1.21.11
- Java 21
- NuVotifier(プラグイン名 `Votifier`)

# Installation method
Please place the .jar file in the Paper plugins folder.

.jar ファイルを Paper の plugins フォルダに置き、サーバーを再起動してください。

# Features
- 投票があると、オンラインの全員に `broadcast-message` を表示します
- 投票した人がオンラインなら、`vote-command-list` のコマンドをコンソールから実行し、渡し終わったら本人に `vote-message` を表示します
- オフラインなら `offline-vote-list` に記録し、次にログインしたときにコマンドを実行して `offline-vote-message` を表示します
- サーバーが重くならないよう、特典のコマンドはその場ではまとめて実行せず、`gift-command-interval-ticks` ごとに 1 つずつ実行します
  - オフライン中の投票分は、ログインしてから `join-gift-delay-ticks` 後に渡し始めます
  - 渡し終わるまでに `offline-vote-start-message-seconds` 秒以上かかりそうなときは、ログインした直後に `offline-vote-start-message` を表示します
  - 投票が続けて届いても、`vote-message` は渡し終わったときに 1 回だけ表示します
  - 渡している途中でログアウトしたり、サーバーを止めたりしたときは、まだ渡し始めていない回数を `offline-vote-list` に戻し、次のログインで渡します(途中まで実行した 1 回分は、渡したものとして数えます)
  - 記録は「ユーザー名,投票サイト名の SHA-256,回数」の形で、同じ人・同じ投票サイトの投票は 1 件にまとめて回数を数えます
  - ログインしたときに、回数分 `vote-command-list` を実行します(最大 `vote-command-list-loop-limit` 回)
  - インベントリが一杯になったら、1 回分だけは `vote-command-list` を実行し(あふれたアイテムは足元に落ちます)、そこで打ち切ります
  - 渡しきれなかった残りの回数分は、`vote-command-list-remaining` を 1 回だけ実行してまとめて渡します(`%count_amount%` が `amount-unit` × 残りの回数に置き換わります。上限は `count-amount-limit`)
  - 記録は最大 `offline-vote-limit-rows` 件です
  - 以前の形式(回数なし)の記録は、起動時に回数 1 として変換します
- 統合版(Floodgate)のプレイヤーにも対応しています。ユーザー名の先頭に `bedrock-prefix`(既定 `.`)が付いた名前を受け付けます

# Config
`plugins/VotifierListener/config.yml`
- `vote-message` — 投票した本人に表示するメッセージ
- `broadcast-message` — 全員に表示するメッセージ(`%name%` はユーザー名、`%service%` は投票サイト名に置き換わります)
- `vote-command-list` — 投票した人に実行するコマンド(`%name%` はユーザー名に置き換わります)
- `vote-command-list-loop-limit` — オフライン中の投票分を渡すとき、`vote-command-list` を実行する最大回数(既定 36。-1 は制限なし)
- `vote-command-list-remaining` — 渡しきれなかった残りの回数分を、まとめて 1 回だけ実行するコマンド(`%count_amount%` は `amount-unit` × 残りの回数に置き換わります)
- `amount-unit` — `%count_amount%` の 1 回あたりの金額(既定 10000)
- `count-amount-limit` — `%count_amount%` の上限(既定 3650000。-1 は制限なし)
- `offline-vote-message` — オフライン中の投票分を渡したときに表示するメッセージ
- `join-gift-delay-ticks` — ログインしてから、オフライン中の投票分を渡し始めるまでの時間(tick。既定 100 = 5 秒。0 以上)
- `gift-command-interval-ticks` — 特典のコマンドを 1 つ実行するごとに空ける時間(tick。既定 10 = 0.5 秒。1 以上)
- `offline-vote-start-message-seconds` — オフライン中の投票分を渡し終わるまでに、この秒数以上かかりそうなときに `offline-vote-start-message` を表示します(既定 10。0 なら毎回表示)
- `offline-vote-start-message` — オフライン中の投票分を渡し始めるときに表示するメッセージ(空なら表示しません)
- `bedrock-prefix` — 統合版のユーザー名の先頭に付く文字。Floodgate の `username-prefix` と合わせてください。空にすると統合版の名前を受け付けません
- `offline-vote-limit-rows` — オフライン中の投票を記録する最大件数
- `offline-vote-list` — オフライン中の投票の記録(プラグインが書き込みます)
- `offline-vote-list-version` — 記録の形式の番号(プラグインが書き込みます。変更しないでください)

# Disclaimer
Do not assume any responsibility by use. Please use it at your own risk.

## ビルド

JDK 21 が必要です。Gradle はラッパー(`gradlew`)が自動でダウンロードするので、別途インストールする必要はありません。

```
gradlew.bat clean build
```

(macOS / Linux では `./gradlew clean build`)

## IntelliJ IDEA でのビルド手順

本プロジェクトはビルドツールに Gradle を使用しています。
IntelliJ IDEA 上で正しくプラグイン（JARファイル）を生成するには、以下の手順を実行してください。
「ビルド → アーティファクトのビルド」はクラスファイルが入らないことがあるので使わないでください。

### 🛠️ ビルド手順

1. IntelliJ IDEA の画面右端にある **「Gradle」タブ** をクリックして開きます。
2. プロジェクト名（VotifierListener）を展開し、 **`Tasks`** ツリーを開きます。
3. リスト内にある **`clean`** をダブルクリックして実行します（古いビルドキャッシュを削除します）。
4. 続けてリスト内にある **`build`** をダブルクリックして実行します。

### 📦 生成されたファイルの場所
ビルドが成功すると、プロジェクトのルート直下に `build/libs` フォルダが作成（または更新）され、その中に中身の詰まった正しい JAR ファイルが生成されます。

* **生成先:** `build/libs/VotifierListener-<version>.jar`(例: `VotifierListener-1.2.jar`。バージョンは `gradle.properties` の `version`)

この JAR ファイルを Minecraft サーバーの `plugins` フォルダに配置してください。

## 開発(IntelliJ IDEA で Claude Code を使う)

このリポジトリには、AI コーディングツール [Claude Code](https://docs.claude.com/ja/docs/claude-code/overview) 向けの作業ルールを書いた `CLAUDE.md` があります。IntelliJ IDEA で使う手順は次のとおりです。

1. Claude の有料プラン(Pro / Max)か、Anthropic API のアカウントを用意します。
2. Windows では、先に [Git for Windows](https://git-scm.com/downloads/win) をインストールします。
3. Claude Code 本体をインストールします。Windows では PowerShell で次を実行します。
   ```
   irm https://claude.ai/install.ps1 | iex
   ```
4. IntelliJ IDEA の「設定 → プラグイン → Marketplace」で「Claude Code」を検索してインストールし、IDE を再起動します。検索結果には Anthropic 以外が作った似た名前のプラグインも表示されます。プラグイン名の下に書かれた提供元が「Anthropic」になっているものを選んでください。
5. プロジェクトを開いて、ターミナルで `claude` を実行します(`Ctrl+Esc` でも起動できます)。初回はブラウザでログインします。

起動すると `CLAUDE.md` が自動で読み込まれ、このプロジェクトの設計方針に沿って作業します。

## ライセンス

[LICENSE](LICENSE) を参照してください。

## kubotan へのメモ

リポジトリを新規作成したら、**必ず Watch を設定すること**(忘れない!)。
GitHub の自動 Watch 機能は 2025 年 5 月に廃止されたため、設定しないと他の人が立てた issue や PR の通知が届かない。

1. リポジトリのページ右上の **「Watch」** を押す
2. **「Custom」** を選び、**Issues**、**Pull requests**、**Security alerts** にチェックを入れる

あわせて、リポジトリの **Settings → Advanced Security** で次の項目を ON にすること。

- **Private vulnerability reporting**: 脆弱性を非公開で報告してもらえるようにする
- **CodeQL analysis**: 「Set up」から **Default** を選び、コードの脆弱性を自動で検査する
- **Secret Protection**(Secret scanning)と **Push protection**: トークンなどの秘密情報がコミットに含まれていないか検査し、含まれる push を止める
- **Dependabot alerts**: 依存ライブラリの既知の脆弱性を知らせる(自作のリポジトリと、独自の変更を入れたフォークだけ。変更のないフォークは OFF のまま)
