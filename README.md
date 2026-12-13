# A-II Player

Android 10以降で端末内の音楽と動画を再生するプレイヤーです。曲と動画をペアにして再生位置を合わせたり、縦長の動画を連続再生したりできます。音楽と動画へのアクセス権限は別々に管理できます。

## インストールと更新

- [公開済みのバージョン](https://github.com/sc8z35a-collab/A-II/releases/latest)でバージョン番号と更新内容をご確認ください。
- 修正を試す場合は、[GitHub Actions](https://github.com/sc8z35a-collab/A-II/actions/workflows/build-apk.yml)の成功した実行から `A-II-Player-preview` をダウンロードして展開します。GitHubへのログインが必要です。保存期間は14日です。
- プレビュー版は `com.aii.player.debug` です。通常版の `com.aii.player` と併用でき、登録情報も分かれます。CI実行ごとにデバッグ署名が変わるため、プレビュー版同士の上書き更新は保証されません。

**v1.0.0を使用中の方へ**　この版には異なるデバッグ証明書で署名されたAPKがあります。証明書が異なる版への上書き更新はできません。アンインストールするとお気に入り、ペア、非表示設定などのアプリ内データも消えます。既存データを残したい方は、通常版を残したままプレビュー版で動作を確認してください。

## ビルドとテスト

JDK 21、Android SDK Platform 37、Build Tools 36.0.0 と 37.0.0、Python 3を使用します。Android SDKのパスを `ANDROID_HOME` または `local.properties` の `sdk.dir` で指定します。

```sh
./gradlew testDebugUnitTest lintDebug
python3 -m unittest discover -s scripts -p 'test_*.py'
./gradlew assembleDebug assembleRelease
```

デバッグAPKは `app/build/outputs/apk/debug/app-debug.apk` です。鍵の指定がない場合、リリースAPKは `app/build/outputs/apk/release/app-release-unsigned.apk` になります。インストールには署名が必要です。テストとLintのレポートは `app/build/reports/` に出力されます。

## 音声検証の範囲

設定画面の検証では、44.1 kHzと48 kHzの16ビット・ステレオWAVをMedia3の再生処理に通し、`AudioOutput.write()` に渡るデータを比較します。先頭20ミリ秒はクリック防止のフェードインがあるため除外します。1サンプルを1 LSBだけ変更したデータで差分検出も確認します。

自動テストには96 kHzの16・24・32ビットPCMを含めています。32ビット整数出力はAndroid 12以降の対応経路で使用します。非対応の場合は浮動小数点に変換され、下位ビットが変化する場合があります。Media3更新時は `HighResolutionPcmTest` で整数出力とフォールバックの両方を確認してください。

入力とAudioTrackの形式一致、USBの優先設定、アプリ内のサンプル一致だけでは、OSのミキサーや実機のDACを通った出力の一致は証明できません。ADBで同一ファイル、音量、出力先の経路を比較するには次を実行します。

```sh
python3 scripts/verify_audio_flinger.py --aii-package com.aii.player.debug
python3 scripts/verify_audio_flinger.py --compare audio_flinger_reference.txt audio_flinger_aii.txt
```

通常版は `--aii-package` を省略します。複数の音声トラックが検出されたら他の再生を停止し、必要に応じて `--ref-pid` と `--aii-pid` で対象を指定します。

## リリース前の実機確認

1. Android 14以降で動画の全件許可、選択許可、拒否、再許可を順に試し、許可した範囲の表示と再許可後の登録情報を確認します。ゴミ箱から戻したファイルでも確認します。
2. 曲と動画の切替中に一時停止、シーク、連続切替を試します。切替先が読めない場合は元の再生が維持されることを確認します。
3. ショート動画の再生中に他アプリで音声を再生し、手動停止、イヤホン切断、画面の復帰、ピクチャー・イン・ピクチャーでの挙動を確認します。
4. USB DACの抜き差しと44.1／48／96 kHzの切替で実際のルートと診断表示を照合します。Android 10ではフレーム保存も確認します。

## 配布用署名の設定

鍵は管理者が安全な場所で作成し、バックアップを保管してください。リポジトリやログに鍵やパスワードを含めないでください。GitHubの **Settings → Secrets and variables → Actions** に以下を登録します。

| 種類 | 名前 | 値 |
| --- | --- | --- |
| Secret | `AII_KEYSTORE_BASE64` | キーストアをBase64で1行に変換した値 |
| Secret | `AII_KEYSTORE_PASSWORD` | キーストアのパスワード |
| Secret | `AII_KEY_ALIAS` | 署名鍵のエイリアス |
| Secret | `AII_KEY_PASSWORD` | 署名鍵のパスワード |
| Variable | `AII_SIGNER_SHA256` | 署名証明書のSHA-256フィンガープリント |

フィンガープリントは `keytool -list -v -keystore <キーストア> -alias <エイリアス>` で確認します。ローカルでGradleに署名させる場合はBase64の代わりに `AII_KEYSTORE_PATH` にキーストアの絶対パスを指定し、残り3つのSecretに相当する環境変数を設定します。

公開時は `app/build.gradle.kts` の `versionCode` を増やし、`versionName` を新しいバージョン番号（例 `1.0.2`）に変更します。`main` の検証成功後、証明書の固定値を設定済みの場合だけ署名と公開が実行されます。同じタグは上書きしません。署名設定後はActions画面から `main` のワークフローを手動実行できます。

`scripts/test_release.sh` はテスト専用の一時鍵とGitHub CLIのモックを使い、署名の不一致やバージョンの重複を拒否できることを確認します。実際の公開は行いません。
