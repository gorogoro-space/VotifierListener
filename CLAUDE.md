# VotifierListener

NuVotifier の投票を受け取り、投票したプレイヤーにプレゼント(コンソールからのコマンド実行)を渡す Paper 用プラグイン(Paper 1.21.11 以降・Java 21 必須)。
リポジトリ: https://github.com/gorogoro-space/VotifierListener (GPL-3.0)

## 作業の進め方(必ず守ること)

- **設計が確定するまで実装しない。** 機能追加や仕様変更は、まず設計案(何を・なぜ・どう変えるか、影響範囲)を提示し、承認を得てからコードを書く。
- 判断が必要な点は、選択肢を示して質問する。勝手に決めない。
- やり取りは日本語で行う。新しく書くコードのコメントは日本語でよい。既存の英語のコメントは、頼まれない限り書き換えない。
- 変更は必要最小限にする。頼まれていないリファクタリングや機能追加はしない。
- 作業後は、変更・追加・削除したファイルの一覧と変更内容を報告する。
- 仕様を変えたら README.md と CLAUDE.md も合わせて更新する。
- `git push` の前には必ず確認を取る。コミットは意味のある単位で分ける。
- リポジトリへの初回の `git push` の前には、「GitHub で Watch 設定(Custom → Issues・Pull requests・Security alerts)と、Private vulnerability reporting・CodeQL・Secret scanning(Push protection を含む)・Dependabot alerts の有効化はしましたか?」と日本語で確認する。自動 Watch は廃止されており、設定しないと issue や PR の通知が届かない。
- コミットメッセージや PR に `Co-Authored-By: Claude` などの署名を付けない。`.claude/` は Git に入れない(`.git/info/exclude` で除外する)。
- 実装中に設計の抜けや穴に気づいたら、黙って対処せず報告して相談する。
- プルリクエストをチェックするときは、次の観点で確認して報告する。
  - 変更概要(何を・なぜ変えているか)
  - 脆弱性(権限チェックの漏れ、入力値の検証、パスの扱い、コマンドに埋め込む文字列の検証など)
  - 安全面(データの破損・消失、再読み込み時の後始末、他プラグインの妨げなど)
  - 性能(TPS など)の低下(高頻度イベントでの重い処理、メインスレッドでの同期 I/O、定期タスクの追加など。「最重要の設計方針」に沿っているか)

## 環境

- Paper 1.21.11(`io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT`、`compileOnly`)/ `plugin.yml` の `api-version: '1.21.11'`(1.21.11 未満のサーバーでは読み込まれない)
- NuVotifier 2.7.2(jitpack の `com.github.NuVotifier:NuVotifier:2.7.2`、`compileOnly`)。`plugin.yml` の `depend: [Votifier]`(NuVotifier のプラグイン名は `Votifier`)
- **Java 21 必須。** `build.gradle.kts` の toolchain で JDK 21 を使い、Java 21 の class ファイルを出力する。勝手に変えない
- ビルド: Gradle(Kotlin DSL、wrapper 9.7.1)。`gradlew.bat clean build`(Windows)。**JDK 21 で実行する**(`JAVA_HOME` を `C:\Program Files\Java\jdk-21` にする。既定の `java` は JDK 27)。「ビルドして」と言われたら常にクリーンビルドする。成果物は `build/libs/VotifierListener-<version>.jar`
  - IntelliJ の「アーティファクトのビルド」はクラスファイルが入らないことがある。必ず Gradle でビルドする
- バージョンは `gradle.properties` の `version` だけで管理する。`plugin.yml` の `version: '${version}'` は `processResources` でビルド時に置き換わる
- `ChatColor` など非推奨の API を使っているため、コンパイル時に deprecation の警告が出る(Maven から Gradle に移したときからそのまま。直すのは頼まれたとき)
- パッケージ: `space.gorogoro.votifierlistener`(**すべて小文字**。大文字が混ざると plugin.yml の main と一致せず起動しない)
- 動作確認はサーバーを再起動して行う。PlugManX での読み込みは権限やコマンドの登録が不完全になることがある

## 最重要の設計方針

### TPS に影響させない
- 高頻度イベント(PlayerInteractEvent、PlayerMoveEvent、AsyncPlayerChatEvent など)を使うときは、安い判定を先に行い、対象外なら即座に抜ける
- BlockPhysicsEvent、VehicleMoveEvent など発生頻度が極端に高いイベントは使わない
- メインスレッドでファイルや DB の同期 I/O をしない(起動時・リロード時に一度だけ行う小さなファイルの読み込みは除く)
- 設定ファイルを追加する場合は、起動時・リロード時に一度だけ解析して保持する
- 定期タスクは最小限にし、追加するときは頻度と理由を設計案に書く
  - 今ある定期タスクは、特典の待ち行列のタスクだけ。待ち行列に予定があるときだけ動き、`gift-command-interval-ticks`(既定 10 tick)ごとに特典のコマンドを 1 つ実行する。空になったら止める(重い特典のコマンドが同じ tick に重ならないようにするため)

### 投票の安全性
- 投票のユーザー名は外部(投票サイト)から届き、`vote-command-list` のコマンドにそのまま埋め込まれる。ユーザー名の検証(英数字と `_`、統合版はプレフィックス付き)を緩めない
- 投票サイト名はそのまま保存せず、SHA-256 にして `offline-vote-list` に保存する

### データの保存
- `plugins/VotifierListener/config.yml` の `offline-vote-list` に、オフライン中の投票を `ユーザー名,投票サイト名の SHA-256,回数` の形で保存する。旧形式(回数なし)は起動時に回数 1 に変換し、`offline-vote-list-version: 2` を書き込んで再変換しない。**このマークは jar 内の config.yml に入れない**(既定値が読まれ、既存サーバーで変換が飛ばされるため)
- 現状は `saveConfig()` をメインスレッドで同期的に呼んでいる(オフラインの人への投票時・記録のある人のログイン時・特典を渡している途中で抜けたときと止めたときに戻す行があった場合と、起動時の旧形式の変換のみ。Maven から Gradle に移したときからそのまま。直すのは頼まれたとき)
- プラグインフォルダ以外には何も書き込まない

### 他プラグインとの関係
- 既存の機能(例: GSit、看板の click_event など)を妨げないこと。イベントをキャンセルする範囲は必要最小限にする

## 機能仕様

(現在の実装の動作。仕様を変えたらここを更新する)

- **投票時(`VotifierEvent`)**: ユーザー名を検証し、不正なら警告ログを出して何もしない
  - Java 版: `^[_a-zA-Z0-9]{3,16}$`
  - 統合版: config.yml の `bedrock-prefix`(既定 `.`。Floodgate の `username-prefix` に合わせる)で始まり、残りが英数字と `_` の 1 文字以上、全体で 16 文字以内。`bedrock-prefix` が空なら統合版の名前は受け付けない
  - オンラインの全員に `broadcast-message`(`%name%`、`%service%` を置換)を送る
  - 本人がオンライン(`getPlayerExact`)なら、その場では実行せず、1 回分を本人の特典の予定に足す(下の「特典の待ち行列」)。ログイン後に遅らせている途中なら、その予定に足す(遅らせた時間の後から渡す)
  - インベントリが一杯でも 1 回分を実行する(あふれたアイテムは足元に落ちる)
  - 投票時の分を渡し終わったら `vote-message` を 1 回だけ送る(何回分まとまっても 1 回)
  - オフラインなら `offline-vote-list` に記録する。同じ人・同じ投票サイトの行があれば回数を +1(上限に関係なく数え続ける)、無ければ回数 1 の行を追加して名前順に並べ替える。`offline-vote-limit-rows` を超えたら 先頭(名前順で最初)から削って上限の件数だけを残す(以前は `subList(1, 上限)` で、上限 − 1 件しか残らなかった)
- **ログイン時(`PlayerJoinEvent`)**: `offline-vote-list` から本人の名前の行(大文字と小文字は区別しない)を取り出し、回数の合計を渡す。途中で例外が起きても二重に渡さないよう、本人の行を消して保存してから渡す
  - 特典の予定を作り、`join-gift-delay-ticks`(既定 100 tick = 5 秒、0 以上)後に待ち行列に入れる
  - `vote-command-list` を 1 回分ずつ、最大 `vote-command-list-loop-limit` 回(既定 36、負なら制限なし)実行する。ログイン時の分の新しい 1 回分を始める前にインベントリ(防具・オフハンドを除く 36 マス)に空きが無ければ、その 1 回分だけ実行して(足元に落ちる)、残りのログイン時の分はまとめ払いに回す(投票時の分は回さない)
  - 残りの回数分は、`vote-command-list-remaining`(既定 `money give %name% %count_amount%`)を 1 回だけ実行する。`%count_amount%` は `amount-unit`(既定 10000)× 残りの回数で、`count-amount-limit`(既定 3650000、負なら制限なし)を上限とする。渡せなかったアイテムの分は残さない
  - コマンドの実行回数は最大で `vote-command-list-loop-limit` × コマンド数 + `vote-command-list-remaining` のコマンド数に抑えられる(TPS 対策)
  - 渡し終わるまでの見込み(コマンドの数 × `gift-command-interval-ticks` ÷ 20 秒。遅らせる時間は含めない)が `offline-vote-start-message-seconds`(既定 10、0 以上)以上なら、ログインした時点で `offline-vote-start-message` を送る(空なら送らない)
  - 1 回以上渡したら、渡し終わったときに `offline-vote-message` を 1 回送る
  - 3 列でない行は、誰かがログインしたときに削除される(以前からの動作)
- **特典の待ち行列**: 特典のコマンドは、メインスレッドのタスクで `gift-command-interval-ticks`(既定 10 tick = 0.5 秒、1 以上)ごとに 1 つずつ実行する。タスクは予定が入ったときに開始し、空になったら止める
  - 予定は 1 人に 1 つ。同じ人の分は回数を足してまとめる。渡す順番は、ログイン時の分(`vote-command-list` → `vote-command-list-remaining`)、投票時の分。複数の人の予定は入った順に 1 人ずつ処理する
  - 1 人の予定は、`offline-vote-list` の行・ログイン後に遅らせている途中・待ち行列のどれか 1 か所にだけ置く。移すときは元の場所から先に取り除く(二重に渡したり、二重に戻したりしないため)
  - 抜けたとき(`PlayerQuitEvent`)、実行する時点でオフラインだったとき、プラグインを止めるとき(`onDisable`)は、まだ始めていない回数を `offline-vote-list` に戻して保存する。投票サイトの欄は `VotifierListener:requeue` の SHA-256。途中まで実行した 1 回分(と途中まで実行した `vote-command-list-remaining`)は渡したものとして数え、戻さない
  - `onDisable` ではタスクをすべて取り消し、全員分を戻してから `saveConfig()` を 1 回だけ呼ぶ。サーバーの異常終了のときだけ、待ち行列にあった分が失われる
  - PlugMan での入れ替え時は、`onEnable` でオンラインの全員について、ログイン時と同じ処理(行の削除はまとめて行い、保存は 1 回)をする
  - 設定値が範囲外なら、起動時に警告を出して既定値を使う
- 例外は `logStackTrace` でスタックトレースを警告ログに出す

## 過去にハマった点(他プロジェクトでの経験)

- `config.getString(path, "")` のように既定値を渡すと、jar 内 config.yml の既定値が参照されない。既定値なしで取得して null を判定すること
- plugin.yml で `default: true` にした権限でも、登録されないと Bukkit は「OP のみ」として扱う。全員向けの機能を権限で縛らない

## ファイル構成

- `src/main/java/space/gorogoro/votifierlistener/VotifierListener.java` — メインクラス。投票の受け取り、ログイン時のオフライン分の受け渡し、config.yml の保存をすべて持つ
- `src/main/resources/plugin.yml` — プラグイン定義
- `src/main/resources/config.yml` — メッセージ、実行するコマンド、統合版のプレフィックス、オフライン投票の記録
- `build.gradle.kts` / `settings.gradle.kts` / `gradle.properties` — Gradle の設定(バージョンは `gradle.properties`)
