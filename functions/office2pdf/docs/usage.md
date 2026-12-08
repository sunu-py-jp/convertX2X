# office2pdf 利用ガイド

## 変換方針

PDFはAzure AI Document Intelligenceへの中間入力です。Officeの印刷組版を
再現するのではなく、内容を欠落させにくく、文字・表を読み取りやすい形へ
正規化します。

- Excel: 表示シートごとに、値のある行・列を一つの表へまとめます。空列を挟んだ
  左右の補足表も同じ表に入ります。数式は再計算せず保存済み値を使います。
- Word: 本文、見出し、箇条書き、表、対応画像を本文順に配置します。`.docx` と旧形式 `.doc`
  （Word 97-2003）は同じ配置処理を通ります。`.doc` ではフィールドを実行せず保存済みの
  表示だけを使い、変更履歴で削除された文字と隠し文字は含めません。見出しはスタイル名
  （`heading N` / `見出し N`）またはアウトラインレベルで判定します。
- PowerPoint: 変換対象のスライドをPOIのJava2D描画で1スライド1ページにします。
  スライド画像に検索用の非表示テキストを重ねるため、見た目を保ちながら
  PDFビューアーで日本語も検索できます。対象はPOIが文字として描画する
  テキストボックス、図形、グループ内の図形、表です。POIが描画できない
  SmartArt・グラフなどの文字は検索対象にならない場合があります。
  行送りは文字サイズの1.2倍を基準にします。Windows版PowerPointの
  ＭＳ ゴシックとNoto Sans JPで確かめた値で、行の高さが大きい書体では
  PowerPointより行間が詰まって見える場合があります。

`.pptx` の非表示スライドは除外します。旧形式 `.ppt` の非表示スライド除外は
未対応のため、非表示スライドもPDFの表示と検索用テキストに含まれます。

PowerPointの検索用テキストは同期HTTP・非同期HTTP・直接Queueで既定で付与され、
追加オプションは不要です。画像内の文字のOCRは行わないため、その文字は検索できません。
同梱フォントで表せない文字は検索用テキストのみ `□` に置き換え、reportに
`PDF_TEXT_GLYPH_UNSUPPORTED` を記録します。スライド画像には影響しません。

外部参照やリンク先へアクセスしません。暗号化ファイルは対象外です。

拡張子と中身が一致しない `.doc`（`.docx` や別のOffice形式を改名したもの）と、Word 95以前の
形式は `UNSUPPORTED_FORMAT`（415）になります。Word 95以前の文書はWord 97-2003形式または
`.docx` で保存し直してください。

## ローカル起動

必要なものはJava 21、Python 3.10以上、Azure Functions Core Tools v4、Azuriteです。
WindowsではMaven WrapperとCore Toolsの `.cmd` を明示的に解決します。

```shell
cd functions/office2pdf
python scripts/run_local.py        # Windows
# または
python3 scripts/run_local.py       # macOS / Linux
```

既定ポートは `7074`、Playgroundは
`http://localhost:7074/api/playground` です。ビルド済み成果物を再利用する場合は
`--skip-build` を付けます。

同期HTTPの確認例です。

```shell
curl --fail-with-body \
  -H 'Content-Type: application/octet-stream' \
  --data-binary @samples/excel-normalized/input.xlsx \
  'http://localhost:7074/api/convert?filename=input.xlsx' \
  --output document.pdf
```

## 非同期をローカルで使う

`local.settings.example.json` を `local.settings.json` へコピーして次を設定します。

```json
{
  "Values": {
    "AzureWebJobsStorage": "UseDevelopmentStorage=true",
    "CONVERSION_STORAGE_CONNECTION_STRING": "UseDevelopmentStorage=true",
    "CONVERSION_CREATE_RESOURCES": "true"
  }
}
```

`UseDevelopmentStorage=true` の場合、起動スクリプトは既定ポート（Blob `10000`、
Queue `10001`）を確認し、Azuriteが停止中なら起動します。既存プロセスがあれば
そのまま使います。Functionsホストを起動する前に `office2pdf-jobs` コンテナー、
処理Queue、毒Queueを作成します。
非同期設定が空ならQueue関数と保守タイマーを無効化して同期HTTPだけ起動します。

## HTTP API

| メソッド | パス | 内容 |
| --- | --- | --- |
| `POST` | `/api/convert?filename=...` | 生のOfficeファイルを送り、PDFを受け取る |
| `POST` | `/api/jobs?filename=...` | 非同期ジョブを登録する |
| `GET` | `/api/jobs/{id}` | 状態と成果物URLを取得する |
| `GET` | `/api/jobs/{id}/result` | `document.pdf` を取得する |
| `GET` | `/api/jobs/{id}/report` | `report.json` を取得する |
| `GET` | `/api/jobs/{id}/archive` | PDFとreportのZIPを取得する |
| `GET` | `/api/capabilities` | 対応形式と公開上限を取得する |

入力はmultipartではなくファイルのバイト列です。Azureでは変換・ジョブAPIに
`x-functions-key` を付けます。Playgroundとcapabilitiesは匿名で開けます。

## 上限

内容の個数制限は既定で設けません。シート数、行・列数、Wordの段落・表数、
スライド数、図形数に固定上限はありません。リソース枯渇を防ぐ境界だけを設定します。

| 設定 | 既定 | 用途 |
| --- | ---: | --- |
| `CONVERSION_MAX_INPUT_BYTES` | 20 MiB | HTTP・Blobから読む入力全体 |
| `CONVERSION_MAX_OUTPUT_BYTES` | 100 MiB | PDF・report・ZIPの出力境界 |
| `CONVERSION_MAX_PAGES` | `0` | 生成ページ数。`0`は無制限 |
| `CONVERSION_MAX_IMAGE_PIXELS` | 20,000,000 | 1画像または1スライド描画の画素数 |

`host.json` は1インスタンス内のHTTP同時処理とQueueバッチを1にしています。
アプリ内にも変換セマフォを置き、4GB級の従量課金インスタンスで複数の重い
Office変換が同時にメモリを消費しない構成です。大きい入力は非同期Queueへ送り、
Azure側のスケールで並列化します。

## Azureへの配置

MavenパッケージはLinux / Java 21のFunction App向けです。

```shell
./mvnw -B -ntp package
./mvnw -DfunctionAppName='<function-app-name>' azure-functions:deploy
```

Flex Consumptionなどの従量課金Function Appを作成し、必要ならStorage設定を
追加します。接続文字列の代わりに
`CONVERSION_STORAGE__blobServiceUri` と
`CONVERSION_STORAGE__queueServiceUri` を設定するとManaged Identityを使えます。
別Storage・結果通知・保持設定は[直接Queueガイド](direct-queue.md#通知先と保持期間の設定)、
権限・ホスト設定・閉域接続は[共通の配置・運用手順](../../../docs/development.md#8-managed-identity閉域storage結果通知)を参照してください。

## ライセンス

- アプリコード: MIT
- Apache POI / Apache PDFBox: Apache License 2.0
- BIZ UDPゴシック: SIL Open Font License 1.1

同梱フォントは公式リポジトリの固定コミットから取得した未改変TTFです。出典、
ハッシュ、ライセンス本文は `src/main/resources/fonts/bizud/` にあります。

### 単独配布時のライセンス同梱

この機能のディレクトリだけで `./mvnw clean package` を実行できます。
依存JARの版・SHA-256とライセンス原文を検証し、不足や変更がある場合はビルドを失敗させます。
生成する `target/azure-functions/<functionAppName>/` には、`LICENSE`、`NOTICE.md`、
`THIRD-PARTY-NOTICES.txt` と `licenses/` が同梱されます。アプリケーションJARの
`META-INF/` にも同じ通知を収録しています。配布時はこれらと `lib/` を残してください。

ソースを単独配布するときは、このディレクトリ内の `third-party/` とフォントのライセンスを含めて配布してください。
依存関係の原文・出典・ハッシュは [third-party/java](../third-party/java/SOURCE.md) にあります。
