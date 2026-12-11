# A-II Player

**POCO F7（HyperOS 4 / Android 17 [API 37]）** 向けに設計された、**100%無劣化パススルー再生（数値証明機能付き）**＋**YouTube Music風「曲 ↔ 動画」瞬時切替**対応のローカル音楽・動画プレイヤーです。

## 主な特徴

1. **Files / 純正音楽 / Googleフォトと100%同一・アプリ側劣化 0% の再生パイプライン**
   - Google公式 **Jetpack Media3（ExoPlayer 1.11.1）** を採用し、`LosslessRenderersFactory` にて `AudioProcessor = 0段`（イコライザー・音量正規化・独自リサンプリング・速度/ピッチ加工すべて無効）、プレイヤーゲイン `1.0000` 固定、標準 `MediaCodec` + 標準 `AudioTrack`（`USAGE_MEDIA` / `CONTENT_TYPE_MUSIC`）で素通し出力します。
   - 動画ファイルの再生でも音声抽出・再圧縮を一切行わず、元の音声トラックをそのまま再生します。

2. **YouTube Music風の「曲 ↔ 動画」瞬時切替 & 動画チェック登録**
   - **「動画」タブ**：端末内の動画一覧からチェックボックスをONにするだけで「曲」としてライブラリに追加。
   - **同一曲リンク（ペアリング）**：音楽ファイルとMV動画を「同じ曲」としてリンクすると、曲一覧では **1つの曲に統合表示** され、再生画面上部の **`[ 曲 | 動画 ]`** トグルで再生位置を引き継いで瞬時切替できます。
   - **イントロズレ補正（オフセット調整）**：MV冒頭に演出や無音がある曲でも、曲ごとに `±0.1秒 / ±0.5秒 / ±1.0秒` でズレを微調整できます（`videoPos = audioPos + videoOffsetMs`）。

3. **画面オフのバックグラウンド再生（Android 17 / HyperOS 4 準拠）**
   - Android 17（API 37）の Background Audio Hardening に準拠した `MediaSessionService`（`foregroundServiceType="mediaPlayback"`）を搭載。
   - 内蔵スピーカー・Bluetoothイヤホンでの画面オフ連続再生、ロック画面／イヤホンボタン操作、Bluetooth切断時の自動一時停止に対応。
   - 音声モードや画面オフ時は動画デコードを自動停止して省電力化します。

4. **「100%無劣化」を数値で証明する3つの検証機能**
   - **アプリ内リアルタイム信号経路モニタ**（「無劣化証明」タブ）：デコーダ名、入力フォーマット、`AudioTrack` 出力レート、DSP段数（`0`）、ゲイン（`1.0000`）、出力デバイス（内蔵SP / Bluetooth / USB-C）を常時表示。
   - **アプリ内＆自動テスト ビット完全一致セルフテスト**：48kHz / 44.1kHz 16-bit 基準波形を本番と同一の Media3 `WavExtractor` + 0段 `AudioProcessingPipeline` に通し、**ビット一致率 100.000000%・最大誤差 0 LSB・差分（Null残差） −∞ dBFS・相関係数 1.000000000・SHA-256完全一致** を数値証明（さらに 1 LSB 改変を即座に検知する陰性対照実験も同時実施）。
   - **POCO F7実機 ADB 比較スクリプト**（`scripts/verify_audio_flinger.py`）：Files / Googleフォト再生時と A-II Player 再生時の `adb shell dumpsys media.audio_flinger` を自動比較し、OS内部のサンプルレート・形式・ゲイン・エフェクトチェーンの一致を検証。

## ビルド・テスト方法

```bash
# 数値証明テスト・単体テストの実行
./gradlew testDebugUnitTest --info

# デバッグAPKのビルド（app/build/outputs/apk/debug/app-debug.apk）
./gradlew assembleDebug
```

## POCO F7（HyperOS 4）での推奨設定

- 画面オフ時のバックグラウンド再生を安定させるため、インストール後に HyperOS のアプリ情報から **バッテリー節約 →「制限なし」** に設定してください。
- 実機で Files / Googleフォトと音質・経路の完全一致を検証する場合は、PCとUSBデバッグ接続して以下を実行します：

```bash
python3 scripts/verify_audio_flinger.py
```