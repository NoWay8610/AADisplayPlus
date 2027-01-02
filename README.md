# AADisplayPlus

![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-blue)
![Xposed Module](https://img.shields.io/badge/Xposed-Module-blue)
![Android SDK](https://img.shields.io/badge/Android%20SDK-min%2031%20%C2%B7%20target%2037-brightgreen?logo=android)

[日本語](#日本語) | [English](#english)

---

## 日本語

> **注意:** 本プロジェクトの多くは **Vibe Programming**（従来の手書きコードではなく、LLM を活用した反復開発）によって生成・改良されています。利用にあたっては十分ご注意ください。

仮想ディスプレイ（VirtualDisplay）経由でほぼすべての Android アプリを Android Auto 画面へミラーリングできる Xposed / LSPosed モジュールです。**libxposed API 101** に対応し Android 17（API 37）をサポートするほか、車載 GPS 上書き、メディアコントロールバー、車載メーターへのナビ案内中継機能を備えています。

### 主な機能

- **仮想ディスプレイでのアプリミラーリング**: 通常の Android アプリを Android Auto 画面に投影し、タッチ・キー入力の転送や DPI・解像度の調整に対応します。
- **疑似画面分割**: メイン画面とサブアプリを左右 2 画面で表示し、配置サイド（左／右）選択、入れ替え（Swap）、状態記憶に対応します。
- **スマホ側ナビサブディスプレイ**: 案内表示領域をスマホ画面へ独立表示でき、フィットモード切替やユーザー補助を用いた背景黒塗りつぶしに対応します。
- **疑似画面消灯（ブラックアウト）**: 電源ボタンや自動消灯による疑似消灯（有機 EL 向け黒オーバーレイおよび液晶向け最低輝度制御）に対応し、スマホ側 IME 表示時には自動で一時復帰します。
- **音声操作**: ハンドルコントローラーの Voice キー長押しや黒画面ダブルタップでの音声入力起動、およびキャンセル操作に対応します。
- **車載 GPS 上書き**: Android Auto センサーから取得した車載側の GPS・方位・車速を端末へ注入します（車載側が途切れた場合は自動で端末 GPS へフォールバック）。
- **メディアコントロールバー**: 再生中メディア通知をもとに、画面端（上／下）へ操作バーを表示でき、再生モードの復元にも対応します。
- **車載メーター案内中継**: 通知・仮想ディスプレイのユーザー補助ノード・画面内 OCR（`CarNavigationBridge` / `NavVisualScreenAnalyzer`）からナビ案内を解析し、車載メーターへ送信します。アプリ別プロファイル（`nav_profiles.json`）、カスタム 4×4 矢印画像、テキスト JSON による解析結果エクスポート／プロファイルインポートにも対応しています。

### フォーク元・上流プロジェクト

本プロジェクトは [`Masterain98/AADisplay-101`](https://github.com/Masterain98/AADisplay-101) の直接のフォークであり、その上流は [`koalaauto/AADisplay-Beta`](https://github.com/koalaauto/AADisplay-Beta) および [`Nitsuya/AADisplay`](https://github.com/Nitsuya/AADisplay) に由来します。

上流モジュールと同一端末上で競合せず共存できるよう、製品名・パッケージ ID を **AADisplayPlus**（`com.aadisplayplus.app`）へ変更しています。

> **改変表示（GPLv3 第5条(a)）:** 本ソフトウェアは `Masterain98/AADisplay-101` を基に 2026 年に改変され、車載 GPS 上書き、メディアバー、車載メーター案内中継（国内ナビ向け最適化・JSON 入出力を含む）、および **AADisplayPlus** としての名称・パッケージ変更（`com.aadisplayplus.app`）を加えています。

### 動作要件

- Android 12 以降（SDK 31+ / Android 10–11 は非対応）
- **LSPosed**（または libxposed API 101 互換の Xposed 環境）を導入した Root 済み端末
- 正常に動作する Android Auto（`com.google.android.projection.gearhead`）

> 一部の ROM では動作が不安定になったりクラッシュしたりする場合があります。自己責任でご利用ください。

### 使い方

1. **LSPosed**（または互換マネージャー）で **AADisplayPlus** モジュールを有効化し、スコープに **システムフレームワーク** と **Android Auto** を選択します。
2. モジュール設定画面で、起動時に開くアプリ（ランチャー／ナビなど）のパッケージ名を設定します。
3. 必要に応じて以下を設定します：
   - メディアバーおよび通知ベースのナビ案内中継を使う場合は **通知へのアクセス** を許可します。
   - 仮想ディスプレイ上の案内を読み取って車載メーターへ送る場合は **ユーザー補助（`AADisplayPlus`）** を有効化します。
   - 必要に応じて車載画面向けの **DPI**・**解像度** 調整や、Android Auto **プロパティ注入** を行います。

Root 権限はユーザーが設定したシェルコマンド実行にのみ使用します。不要な場合は拒否して構いません。

### ビルドとバージョン管理

APK は原則としてローカル環境で手動ビルド（`:aa-display:assembleRelease` / `:aa-display:assembleDebug`）し、リリースへ手動でアップロードする運用です（GitHub Actions による自動ビルド・自動公開は必須としていません）。

バージョン番号（`versionMajor.versionMinor.versionPatch`）および `versionCode` は [`aa-display/local-version.properties`](aa-display/local-version.properties) で管理されており、`assembleDebug` または `assembleRelease` のビルド成功ごとに `versionPatch` と `versionCode` が自動で +1 インクリメントされます。

明示的にバージョンを指定したい場合のみ、環境変数 `AADISPLAY_VERSION_NAME` と `AADISPLAY_VERSION_CODE` で上書きできます（この場合は `local-version.properties` の自動更新は行われません）。

### ライセンス

上流プロジェクトと同様に **GNU General Public License v3.0 (GPL-3.0)** の下で公開されています。ライセンス本文は [`LICENSE`](LICENSE)（GPLv3 原文）をご参照ください。

---

## English

> **Note:** This project is largely a **vibe programming** product — generated and iterated through extensive LLM-assisted development rather than traditional human-written code. Use with appropriate caution.

An Xposed / LSPosed module that mirrors almost any app onto the Android Auto screen via a VirtualDisplay, built on **libxposed API 101** with support for Android 17 (API 37), plus car head-unit GPS override, a media control bar, and car instrument cluster navigation relay.

### Features

- **VirtualDisplay App Mirroring**: Projects ordinary Android apps onto the Android Auto screen with touch/key routing and optional DPI / resolution tuning.
- **Pseudo Split-Screen**: Runs a primary and secondary app side-by-side with configurable pane side (left/right), pane swap, and state persistence.
- **Phone Navigation Sub-Display**: Displays the guidance panel on the phone screen with selectable fit modes and Accessibility-backed black background masking.
- **Pseudo Screen-Off (Blackout)**: Supports power-button and auto blackout using an OLED black overlay and LCD minimum backlight control, with automatic temporary resume when the phone-side IME appears.
- **Voice Control**: Supports launching voice input via steering-wheel Voice key long-press or double-tap on the blackout screen, as well as canceling active voice input.
- **Car GPS Override**: Injects head-unit GPS, compass bearing, and speed from Android Auto sensors into the device (with automatic phone-GPS fallback when stale).
- **Media Control Bar**: Optional docked media bar (top/bottom) driven by active media notifications, with playback mode restoration.
- **Car Instrument Cluster Navigation Relay**: Parses navigation guidance via notifications, VirtualDisplay Accessibility nodes, or on-device OCR (`CarNavigationBridge` / `NavVisualScreenAnalyzer`), with per-app profiles (`nav_profiles.json`), custom 4x4 arrow atlases, and plain-text JSON feedback export/import.

### Upstream

This project is a direct fork of [`Masterain98/AADisplay-101`](https://github.com/Masterain98/AADisplay-101), which derives from [`koalaauto/AADisplay-Beta`](https://github.com/koalaauto/AADisplay-Beta) and [`Nitsuya/AADisplay`](https://github.com/Nitsuya/AADisplay).

Renamed to **AADisplayPlus** (package `com.aadisplayplus.app`) so it can coexist cleanly without conflicting with upstream modules on the same device.

> **Modification Notice (GPLv3 §5a):** Modified from `Masterain98/AADisplay-101` in 2026 to add car GPS override, media bar, car instrument cluster navigation relay (including Japanese navigation app tuning and JSON profile export/import), and **AADisplayPlus** branding/packaging (`com.aadisplayplus.app`).

### Requirements

- Android 12+ (SDK 31+; Android 10–11 unsupported)
- Rooted device with **LSPosed** (or a compatible Xposed environment supporting libxposed API 101)
- Working Android Auto (`com.google.android.projection.gearhead`)

> Some ROMs may be unstable or crash — use at your own risk.

### Usage

1. Enable **AADisplayPlus** in **LSPosed** (or compatible manager), scoped to **System Framework** + **Android Auto**.
2. Set your default launch app's package name in the module settings.
3. Optional:
   - Grant **Notification Access** for the Media Control Bar and notification-based navigation relay.
   - Grant **Accessibility Access** (`AADisplayPlus`) to read VirtualDisplay navigation guidance for the car instrument cluster.
   - Tune **DPI** and **resolution** for the car screen, or inject Android Auto **properties**.

Root is only used for user-configured shell commands — deny it if you don't need that.

### Building & Versioning

APKs are normally built locally (`:aa-display:assembleRelease` / `:aa-display:assembleDebug`) and uploaded manually when publishing a release, rather than relying on automated CI builds.

The version name (`versionMajor.versionMinor.versionPatch`) and `versionCode` are managed in [`aa-display/local-version.properties`](aa-display/local-version.properties), and both `versionPatch` and `versionCode` automatically increment by `1` after each successful `assembleDebug` or `assembleRelease` build.

When an explicit version is needed, you can override it with `AADISPLAY_VERSION_NAME` and `AADISPLAY_VERSION_CODE` environment variables (which skips auto-incrementing `local-version.properties`).

### License

This project remains licensed under the **GNU General Public License v3.0 (GPL-3.0)**, the same license as upstream — see [`LICENSE`](LICENSE) (verbatim GPLv3 text).
