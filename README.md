# Flydroid PAD

Flydigi **Vader 5 Pro** を Android で使うためのアプリです。

1. **Space Station 相当の設定**:PC 版 Flydigi Space Station がコントローラーに送るのと同じ USB コマンドを使い、
   ボタン割り当て・連射・スティックのデッドゾーン/カーブ・トリガーのストローク・振動・ジャイロ・ライト・
   本体設定(スリープ、精度、クイック切替など)を Android から変更します。
2. **有線 / 2.4GHz レシーバーでのゲームパッド化**:Android のカーネルは Flydigi の USB ID (37d7:2401) を
   Xbox コントローラーとして認識しないため、このアプリが入力を読み取り、Shizuku 経由で
   仮想ゲームパッド(Xbox 360 互換 / 汎用 / DualSense 互換)としてゲームに渡します。

> Windows 版 Space Station そのものは Android では動作しません。このアプリは同じ通信を自前で実装したものです。
> Flydigi 社とは関係のない非公式アプリです。

## ダウンロード

[Releases の「最新ビルド」](https://github.com/END2120/Flydroid-PAD/releases/tag/latest) から `Flydroid-PAD.apk` を入れてください。
main ブランチに push するたびに GitHub Actions が自動でビルドします。

## 使い方

### 設定を変える
1. Vader 5 Pro を USB ケーブルでつなぐか、2.4GHz レシーバーを挿します(USB-C 変換が必要な場合があります)。
2. アプリを開き、USB の使用を許可します(「常に使用」にチェックすると次から自動)。
3. 「プロファイル」タブで 1〜4 を選んで編集し、下の「保存」でコントローラーに書き込みます。
   - プロファイルを選ぶと、コントローラーもそのプロファイルに切り替わります(本体の仕様)。
   - 読み込んだプロファイルは自動でバックアップされ、「バックアップ」から戻せます。
4. 「本体設定」タブでスリープ時間、スティックの精度・感度、クイック切替などを変更できます。

### ゲームパッドとして使う
1. [Shizuku](https://shizuku.rikka.app/) を入れて起動します(ワイヤレスデバッグ経由、または root)。
2. 「ホーム」タブで Shizuku の許可を与え、仮想コントローラーの種類を選んで「開始」を押します。
   - **Xbox 360 互換**:多くのゲーム向け。
   - **汎用ゲームパッド**:C/Z・背面ボタン・LM/RM を個別のボタンとして送れます(エミュレーター向け)。
   - **DualSense 互換**:ゲームからの振動とジャイロが使えます。
3. 動作中は通知が出ます。電池の最適化を外しておくと止められにくくなります。

## 注意
- Vader 5 Pro への設定の**書き込み**は、プロトコルを調べた OpenFlydigi でもまだ実機での確認例が少ない部分です。
  問題があればアプリの「ログ」タブで「通信内容を記録する」をオンにして、ログを共有してください。
- Bluetooth 接続には対応していません(Bluetooth では Android が標準でゲームパッドとして認識します)。
- マクロ・キーボード割り当ては表示のみで、編集はできません。

## ビルド
JDK 17 と Android SDK があれば `./gradlew assembleDebug` でビルドできます。

## クレジット
プロトコルは [OpenFlydigi](https://github.com/mkaliaha/openflydigi)(MIT / CC0)、SDL、
[flydigi-vader5](https://github.com/BANANASJIM/flydigi-vader5) の調査結果に基づいています。詳細は [NOTICE.md](NOTICE.md)。
