# Office → Markdownの実装

[マニュアルの入口](README.md) · [共通の作業手順](development.md)

`functions/office2md` の変換処理を修正・拡張するための実装案内です。Java 21 と Apache POI を使う Azure Functions アプリです。埋め込み画像のOCRは、設定されたDocument Intelligenceへ委譲します。

利用・配置手順は [利用ガイド](../functions/office2md/docs/usage.md)、API一覧は [HTTP API](../functions/office2md/docs/usage.md#http-api)、環境変数は [上限](../functions/office2md/docs/usage.md#上限) と [直接Queue投入](../functions/office2md/docs/direct-queue.md) を参照してください。[初期設計メモ](designs/office2md.md) は判断理由と確認観点を記録した参考資料です。

## 責務とソース

Javaのルートパッケージは `com.convertx2x.office2md` です。`conversion`・`drawing`・`word`・`presentation` は Azure SDK に依存せず、呼び出し元から渡されたファイルだけを処理します。

| 責務 | 主な実装 |
| --- | --- |
| 共通入口、形式選択、プロセス内の同時実行制御 | [OfficeMarkdownService](../functions/office2md/src/main/java/com/convertx2x/office2md/conversion/OfficeMarkdownService.java) |
| Wordの本文・表・変更履歴・脚注、DrawingML/VML | [WordMarkdownConverter](../functions/office2md/src/main/java/com/convertx2x/office2md/word/WordMarkdownConverter.java)、[WordDrawings](../functions/office2md/src/main/java/com/convertx2x/office2md/word/WordDrawings.java) |
| PowerPointの本文・図形文字・保存された接続・参考画像 | [PowerPointMarkdownConverter](../functions/office2md/src/main/java/com/convertx2x/office2md/presentation/PowerPointMarkdownConverter.java)、[PresentationConnections](../functions/office2md/src/main/java/com/convertx2x/office2md/presentation/PresentationConnections.java)、[PresentationRenderer](../functions/office2md/src/main/java/com/convertx2x/office2md/presentation/PresentationRenderer.java) |
| Excelの入力検査、ブック寿命、処理順、Markdownの組み立て | [ExcelMarkdownService](../functions/office2md/src/main/java/com/convertx2x/office2md/conversion/ExcelMarkdownService.java) |
| 表示値、部分太字・取消線、数式キャッシュ、リンク | [CellMarkdown](../functions/office2md/src/main/java/com/convertx2x/office2md/conversion/CellMarkdown.java)、[Markdown](../functions/office2md/src/main/java/com/convertx2x/office2md/conversion/Markdown.java) |
| 直接罫線による表検出、結合範囲の参照 | [BorderTables](../functions/office2md/src/main/java/com/convertx2x/office2md/conversion/BorderTables.java)、[MergedRanges](../functions/office2md/src/main/java/com/convertx2x/office2md/conversion/MergedRanges.java) |
| Excelの図形文字・接続・参考画像、グループ変換、シート座標 | [DrawingExtractor](../functions/office2md/src/main/java/com/convertx2x/office2md/drawing/DrawingExtractor.java)、[SheetCoordinates](../functions/office2md/src/main/java/com/convertx2x/office2md/drawing/SheetCoordinates.java) |
| 図形の座標変換、参考PNGのJava2D描画 | [DrawingScene](../functions/office2md/src/main/java/com/convertx2x/office2md/drawing/DrawingScene.java) |
| Excel・Wordの保存済み接続の解決と本文、画像のJSON | [DiagramGraph](../functions/office2md/src/main/java/com/convertx2x/office2md/drawing/DiagramGraph.java)、[DiagramMetadata](../functions/office2md/src/main/java/com/convertx2x/office2md/drawing/DiagramMetadata.java) |
| 図形文字の書式抽出・除外と、行の計測・配置 | [DrawingText](../functions/office2md/src/main/java/com/convertx2x/office2md/drawing/DrawingText.java)、[DrawingTextLayout](../functions/office2md/src/main/java/com/convertx2x/office2md/drawing/DrawingTextLayout.java) |
| 一時ファイル、上限、重複画像、report、ZIP・OCR | [ConversionWorkspace](../functions/office2md/src/main/java/com/convertx2x/office2md/conversion/ConversionWorkspace.java)、[ConversionResult](../functions/office2md/src/main/java/com/convertx2x/office2md/conversion/ConversionResult.java)、[ImageMode](../functions/office2md/src/main/java/com/convertx2x/office2md/conversion/ImageMode.java) |
| HTTP/Queueの入口、設定、サービスの共有 | [ConversionFunctions](../functions/office2md/src/main/java/com/convertx2x/office2md/ConversionFunctions.java)、[AppConfig](../functions/office2md/src/main/java/com/convertx2x/office2md/AppConfig.java)、[RuntimeServices](../functions/office2md/src/main/java/com/convertx2x/office2md/RuntimeServices.java) |
| ジョブ状態、重複配送、Blobへの入出力 | [AzureJobService](../functions/office2md/src/main/java/com/convertx2x/office2md/jobs/AzureJobService.java)、[AzureJobStore](../functions/office2md/src/main/java/com/convertx2x/office2md/jobs/AzureJobStore.java)、[JobStore](../functions/office2md/src/main/java/com/convertx2x/office2md/jobs/JobStore.java) |
| 静的UIの配信と安全なプレビュー | [PlaygroundFunctions](../functions/office2md/src/main/java/com/convertx2x/office2md/PlaygroundFunctions.java)、[playground/app.js](../functions/office2md/src/main/resources/playground/app.js) |

## 共通入口と形式別の変換

`OfficeMarkdownService` が入力サイズ・拡張子・形式シグネチャを検査し、拡張子ごとに登録した [OfficeMarkdownConverter](../functions/office2md/src/main/java/com/convertx2x/office2md/conversion/OfficeMarkdownConverter.java) の実装へ渡します。対応形式の一覧（エラーメッセージ・Playgroundの `supportedFormats`）はこの登録から作るため、形式の追加は「実装を1つ足して登録する」だけで済み、既存形式のコンバーターには手を入れません。形式別コンバーターは本文パーツ型やコンテナーの内容も検査し、拡張子を変えた別形式やマクロを含むファイルを受け付けません。入力は `.xlsx` / `.xls` / `.docx` / `.doc` / `.pptx` / `.ppt` が対象で、PDFは対象外です。

| 拡張子 | 入口 | 共通処理 | 形式固有の読み取り |
| --- | --- | --- | --- |
| `.xlsx` / `.xls` | `ExcelMarkdownService` | （POIの共通ブックモデルで両形式を処理） | — |
| `.docx` | `WordMarkdownConverter` | [WordMarkdownWriter](../functions/office2md/src/main/java/com/convertx2x/office2md/word/WordMarkdownWriter.java)（`[page n]`・ブロックと行番号・表・上限・通知の重複排除）、[WordListNumbers](../functions/office2md/src/main/java/com/convertx2x/office2md/word/WordListNumbers.java)（番号の採番と表示） | XMLの走査、`WordStyles`・`WordNumbering`・`WordDrawings` |
| `.doc` | `LegacyWordMarkdownConverter` | 同上 | HWPFの段落・Run・表・画像、[LegacyWordInline](../functions/office2md/src/main/java/com/convertx2x/office2md/word/LegacyWordInline.java)（フィールドと制御文字の解釈） |
| `.pptx` | `PowerPointMarkdownConverter` | [SlideMarkdownReader](../functions/office2md/src/main/java/com/convertx2x/office2md/presentation/SlideMarkdownReader.java)（読み順・Markdown・図の構成・接続の推定・参考画像）、`PresentationText.assemble`（箇条書きと番号）、`PresentationRenderer`・`PresentationOverlap` | [OoxmlSlideDialect](../functions/office2md/src/main/java/com/convertx2x/office2md/presentation/OoxmlSlideDialect.java)（DrawingMLのXML） |
| `.ppt` | `LegacyPowerPointMarkdownConverter` | 同上 | [BinarySlideDialect](../functions/office2md/src/main/java/com/convertx2x/office2md/presentation/BinarySlideDialect.java)（描画レコード） |

PowerPointは、POIの形式共通モデル（`org.apache.poi.sl.usermodel`）で読める内容を `SlideMarkdownReader` が処理し、形式ごとに保存方法が違う情報だけを [SlideDialect](../functions/office2md/src/main/java/com/convertx2x/office2md/presentation/SlideDialect.java) へ問い合わせます。非表示・プレースホルダー・位置と回転・代替テキスト・表のヘッダー・接続線の保存情報・背景などです。`.ppt` は接続線の接続先をPOIから取得できないため、`BinarySlideDialect` はすべての線を「接続先なし」として返し、共通処理が線端と図形境界の接触から接続を推定します。

Wordは `.docx` がXML、`.doc` がバイナリの文書モデルで、走査は形式ごとに行います。段落・表・ページ区切りをMarkdownへ書き出す処理と番号の採番は共通クラスを通るため、両形式のMarkdown構造・`report.json` のブロック・上限の扱いは同じです。`.doc` の脚注・テキストボックス・コメント・図形は読み取らず、内容があれば `LEGACY_WORD_CONTENT_OMITTED` を警告します。

出力はMarkdown・画像・reportです。Office2MDのPDF出力は廃止し、PDF用ライブラリ・フォントの取り込みも削除しました。同期HTTPはZIP、非同期の `/result` はMarkdown、`/archive` は成果物一式のZIPです。

`ImageMode.IGNORE`（既定）では元の埋め込み画像のファイルとMarkdown参照を保持し、OCRしません。`OCR` では `OcrClient` を介して元画像の可視領域だけを読み取り、画像参照の直後に通常テキストの `画像内の文字（OCR）:` を置き、読み取った文字をその下へ追加します。環境設定だけでは自動実行せず、依頼側のモード指定も必要です。図形・接続の参考PNGはOCR対象外です。本文・表・図形から直接取り出せる文字と関係は従来の抽出を使います。

`ConversionWorkspace.embeddedImage` が画像asset保存・OCR・Markdown・画像ブロックのreportをまとめます。同一文書内の同じ可視画像バイト列はSHA-256でOCR結果を共有し、配置ごとの参照・テキストは残します。抽出時に保持する画像バッファも共有し、保持画像の合計は `maxOutputBytes`、各配置へ出したOCR・画像参照の合計は `maxMarkdownBytes` で先に制限します。OCR失敗・未対応は画像参照と警告を残し、文字がなければ参照だけです。モード未設定時の外部OCR通信はありません。`report.imageMode` と `blocks[].ocr.status`（notRequested / succeeded / noText / skipped / failed）で区別できます。`assets[].sourceKind` は embeddedImage / renderedDiagram / compositeImage です。

`ocr/DocumentIntelligenceOcrClient` は固定の prebuilt-read / API 2024-11-30 を使います。設定されたHTTPSホストへのバイナリ送信と結果ポーリングのみを許可し、リダイレクト・異なるホストへのOperation-Location・任意モデルへの移動を拒否します。資格情報・画像・HTTP応答本文を例外やログへ含めません。通信はテスト時に差し替え、実サービスの精度・疎通・料金は配置先で別途確認します。

| 形式 | 構造・読む順番 | 表・除外対象 |
| --- | --- | --- |
| Excel | 表示シート順、`# [シート名] シート`、座標順 | 直接罫線を持つ通常表と、同じ行範囲の左右の関連値・表。非表示の行列・シートを除外 |
| Word | `[page n]`、文書順、見出しスタイルまたはoutlineのH1〜H6、箇条書き、保存された番号 | ネイティブ表は罫線不要。挿入・移動先を残し、削除・移動元・コメント・ヘッダー・フッター・非表示文字を除外 |
| PowerPoint | 元のスライド番号による `[page n]`、H1、本文・表、図中の項目・接続関係、参考画像 | ネイティブ表は罫線不要。非表示スライド・図形、ノート、ヘッダー・フッターを除外 |

太字・安全なリンクを残し、取消線は本文・表・図形PNG・代替テキストから除去します。各形式の図形文字は検索できる通常のMarkdownとしても出力します。Excelの検出した罫線表は、先頭行に直接塗りつぶしのセルが1つでもあれば見出しとします。2行目以降を見出しへ追加するのは、表の表示対象の各セル（縦結合の続きは除く）がすべて直接塗りつぶされ、先頭から続く間だけです。途中で一部のセルだけ色が付いた行は明細とし、その下でも見出し判定を再開しません。複数行なら各列を上から ` / ` で連結してMarkdownの1行にします。無罫線の角を持つ確定済み格子は、最上段の罫線付き・非空セルを1段の見出しとし、結合の構造を確認できれば下段も見出しへ含めます。それ以外で先頭行に直接セル塗りがなければ空のヘッダーを作り、元の行はすべて明細に残します。Word・PowerPointは明示ヘッダーがなければ空ヘッダーを追加します。Excelでヘッダーと明細の全表示行が同じ幅・位置で明示的に横結合されている列範囲は、1つのMarkdown列に畳みます。一部の行だけ結合されている場合は元の列を保ちます。

### Excelの処理

1. `ExcelMarkdownService.validate` が拡張子・実データの形式・入力サイズを検査する。入力を変換専用の一時ディレクトリへ保存し、マクロ・暗号化などの対象外形式を拒否する。
2. `WorkbookFactory.create(file, null, true)` で読み取り専用のWorkbookを開く。シート数と、書式だけのセルも含む実体セル数を検査する。POIのWorkbookモデルはメモリーに展開される。
3. 表示シートをブック順に処理する。`BorderTables` は元の罫線から通常表を検出し、`TableExpansion` は同じ行範囲にある左右の値・表を取り込む。`CellMarkdown` は表示対象セルの文字列を生成する。非表示行・列と、結合アンカー以外のセルを除外する。
4. `DrawingExtractor` が表示対象の埋め込み画像・図形・保存された接続を読む。明示グループと、確認できた接続でつながる図を単位に、図形文字・接続のMarkdown、構造JSON、参考画像を生成し、配置用の `DrawingBlock` へ渡す。
5. 本文・表・図形を行、列、同位置での優先順に並べる。表に重なる図形は、最後に重なる表の直後へ置く。内容があるシートだけ `# [シート名] シート` を付け、H2以降の見出しや意味上の読む順番は推測しない。図形・接続・OCRのラベルは通常テキストで出す。
6. `document.md` と `report.json` を確定して入力一時ファイルを削除する。戻り値の `ConversionResult` が成果物の寿命を引き継ぐ。

`ConversionResult` は `AutoCloseable` です。`files()` のファイルを読み取る・コピーする・Blobへ送る処理を終えてから閉じます。閉じた後の一時パスを保持しないでください。異常終了時はサービス側で一時ディレクトリを清掃します。

同じJavaプロセスの変換は静的 `Semaphore` で1件ずつ実行します。これは複数インスタンスをまたぐロックではなく、HTTPレスポンスのZIP生成やBlobアップロードまで全処理を直列化するものでもありません。Functionsホスト側の同時実行設定と合わせて容量を評価します。

### Wordの処理

`WordXml` はXML要素を名前空間付きで読み、`WordStyles` が段落・文字の継承書式、`WordNumbering` が番号定義を解決します。本文・表・脚注は同じ表示文字抽出を通します。削除履歴や取消線を先に除外してからリンクを解決し、削除した文字やリンク先を診断へ復活させません。番号は元の値を保つため、Markdownビューアーが連番へ再採番しないよう番号の区切りをエスケープします。

文書先頭に `[page 1]` を付け、明示改ページ、段落の `pageBreakBefore`、Wordが保存した `lastRenderedPageBreak` を順に `[page 2]` 以降として出力します。ページ組版は再計算しないため、保存されていない自動改ページの位置は推測しません。参照された脚注・文末脚注だけを `[^footnote-N]` / `[^endnote-N]` として末尾へ出力します。フィールドは保存済みの表示結果だけを読み、INCLUDETEXTなどの参照先や挿入文書を取得しません。削除された段落記号による段落連結や、結合セルの変更履歴による構造復元は対象外です。

### PowerPointの処理

各表示スライドの先頭に、元のスライド番号を使った `[page n]` を付けます。非表示スライドを除外すると番号は飛びます。`PresentationText` が文字を抽出し、明示タイトルをH1、タイトルなしなら `# スライドN` にします。H2以降の見出しは追加しません。通常本文・表と、合成・グループ・接続に属さない元画像は上→下・左→右の順で出します。単独画像のOCR文字は画像参照の直後に `画像内の文字（OCR）:` とともに入れます。図形のグループや接続は一体で扱い、続けて `図中の項目:`、`接続関係:` と参考画像の参照を出します。図形文字は太字・リンクを保った通常のMarkdownであり、画像やaltを解釈しなくても取得できます。接続先になった通常テキストボックスも図中の項目へ移し、本文と重複させません。関係のない本文はそのまま残します。

`PresentationConnections` は、表示対象の図形IDとコネクターに保存された `stCxn` / `endCxn` だけを使います。開始点の `headEnd`、終端の `tailEnd` にある `triangle` / `stealth` / `arrow` から向きを判定します。丸（●、`oval`）・ひし形（◆、`diamond`）は方向判定では矢印なしとして扱い、JSONの `startArrow / endArrow` には元の端点種類を残します。開始点が `oval`、終端が `triangle` なら `start-to-end`、両端が丸・ひし形なら `undirected` です。未知の端点記号の `arrowheadDirectionAlongLine` は `unknown` です。近さ・横並び・重なりから接続や読む順序を推測せず、近くの文字を分岐ラベルへ結び付けません。参照の欠落・除外済みの対象・重複ID・未知の端点記号は本文で「接続関係不明」と表示し、`DIAGRAM_CONNECTION_UNRESOLVED` を記録します。双方向・無方向・循環・自己接続は保存された関係のまま扱い、実行順へ並べ替えません。

PowerPointの図形・コネクターは、変形後の外接矩形の中心をスライドの縦横3等分に当てはめ、`positionOnSlide` に `left-top` などの9値を記録します。中心がスライド外・取得不能ならJSONの `null` です。Markdownにも日本語で位置を記します。両端に保存された接続先IDがなく、矢印が片端だけにあるコネクターは、見た目の矢印先端方向を `arrowheadPointsToward` に8方向で記録します。曲線・折れ線・長さゼロなど先端方向を確定できないものはJSONの `null` です。このキーは対象のコネクターだけに付けます。保存IDが欠ける端点は、線端が軸に沿った図形の境界に一意に接触する場合だけ接続を補完します。図形の中心位置、矢印の向き、近さ、重なり、線の交差からは接続を補いません。

`report.json` のPowerPoint・Wordは `type: "diagram"` ブロック、Excelは `type: "drawing"` ブロックに `nodes` と `edges` を格納します。PowerPointのIDはスライド内の `shape-N` で、資料全体では `section` と組み合わせて識別します。

| 項目 | 構造 |
| --- | --- |
| `nodes[]` | `id`、形状種類の `type`、取消線除去後の `text`、外接矩形の `x / y / width / height`、9区画の `positionOnSlide`。画像の文字情報は保存済みの `descr`、なければ `title` |
| `edges[]` | コネクターの `id`、解決できた `startId / endId`、端点記号の `startArrow / endArrow`、`positionOnSlide`、`arrowheadDirectionAlongLine`、`connectionResolutionStatus / connectionResolutionReason / connectionResolutionExplanation`。該当する未接続の片方向矢印だけ `arrowheadPointsToward` を追加 |
| `arrowheadDirectionAlongLine` | 保存された線の始点・終点に対する矢印の向き。`start-to-end / end-to-start / bidirectional / undirected / unknown` |
| `connectionResolutionStatus / connectionResolutionReason / connectionResolutionExplanation` | 接続関係の状態・理由コード・日本語説明。`resolved` なら理由と説明は空文字。それ以外は `unresolved` と `MISSING_ENDPOINT / TARGET_UNAVAILABLE / AMBIGUOUS_TARGET / UNKNOWN_ARROWHEAD` |
| `positionOnSlide / arrowheadPointsToward` | 9区画の位置と8方向の矢印先端方向。判定できない値は `null`。後者は対象外の線には付けない |
| `fromId / toId` | `resolved` かつ片方向の接続だけに追加する、向きを反映した始点・終点。未解決の端点キーは省略 |

グループを内部で子要素へ展開して座標を求めますが、個別PNGにはしません。PowerPointは同じスライド内で重なる画像同士、画像と図形・テキストボックス・表を検出し、共通座標と元の重なり順を保って合成します。合成PNGは画像と関連図形の範囲までキャンバスを広げ、余白を透明にします。対応する画像形式は可視領域のPNG/JPEGへ正規化し、矩形切り抜き・回転・反転を適用してから描きます。合成に使った要素は通常の図形PNGや元画像として重複出力しません。通常のテキストボックスの文字は通常本文へ1回だけ残し、図形文字と接続の構造も保持します。

`PresentationRenderer` は合成対象を除く表示要素を、接続・明示グループでまとまる図や、独立した図形群ごとに描画します。通常の参考PNGのキャンバスはスライド寸法です。1スライドから複数の参考PNGや合成PNGになる場合があります。安全に可視領域を準備できない画像形式・非矩形マスク等は原本添付と警告を残し、隠れた文字をOCRへ送らないようスキップします。通常の参考PNGでは保存・継承された単色背景をテーマ参照を含めて反映し、背景指定がなければ白にします。画像・グラデーションなど未対応の背景は白へ置き換えて `UNSUPPORTED_SLIDE_BACKGROUND` を記録し、外部の背景画像は取得しません。外部画像参照と取消線Runは描画前に作業中のモデルから除外します。入力バイト列は変更しません。

参考PNG・合成PNGの中の文字は、[PptFontDrawFactory](../functions/office2md/src/main/java/com/convertx2x/office2md/presentation/PptFontDrawFactory.java) がフォントの置き換えと再改行を補正し、[SpacedParagraph](../functions/office2md/src/main/java/com/convertx2x/office2md/presentation/SpacedParagraph.java) が各行を [LineSpacing](../functions/office2md/src/main/java/com/convertx2x/office2md/presentation/LineSpacing.java) の規則で縦に配置します。[PowerPointLineSpacing](../functions/office2md/src/main/java/com/convertx2x/office2md/presentation/PowerPointLineSpacing.java) の値は「1行は文字サイズの1.2倍、ベースラインは行の上から85%」で、Windows版PowerPointのＭＳ ゴシックとNoto Sans JP（16pt）で測りました。他の書体は未確認で、行の高さが大きい書体ではPowerPointより行間が詰まる可能性があります。POIの既定ではフォントの高さから行送りが決まり、同梱NotoではPowerPointの約1.6倍になっていました。`SpacedParagraph` はPOI 5.5.1の描画処理が読む行の高さ・行間と段落の高さを差し替えているため、POI更新時の重点確認箇所です。行送りの3クラスは `office2pdf` と `ppt-pdf-to-images` にも、`PptFontDrawFactory` は `ppt-pdf-to-images` にも、パッケージ宣言だけが異なる同じ内容で置いています。変更するときはそろえてください。

参考画像のaltは次の6項目のJSONで、`blocks[].metadata` にも格納します。`path` は画像ファイルへの参照です。

```md
![{"type":"接続図","text":"","x":0,"y":0,"width":960,"height":540}](images/diagram-0001.png)
```

PowerPointの通常の参考画像の `type` は「接続図」または「図形」、`text` は空文字、寸法は入力スライドの寸法です。各図形の情報は `nodes` から取得します。添付ファイルのリンクには個別の形状種類・文字・外接矩形と `positionOnSlide` のJSONを使います。座標はスライド左上を原点とし、右がXの正方向、下がYの正方向です。単位はpt（1/72インチ）で固定し、原点・単位・回転角のフィールドは出力しません。図形の外接矩形は変形後の範囲を小数3桁まで丸め、描画余白・ストロークを含みません。

altにはコンパクトなJSONを埋め込み、Markdownの構文になる文字はJSONのUnicodeエスケープで保護します。例えば文字列内の `[`・引用符・バックスラッシュは `\u005B`・`\u0022`・`\u005C` です。JSON化した後に通常の `Markdown.escape` や1行化処理を重ねないでください。Markdownソースのaltにも、レンダリング後の画像の `alt` にも、そのまま `JSON.parse` を適用できます。

RAGへの取り込みでは `[page n]` / H1でスライドを識別し、図中の項目と接続関係を同じチャンクへ残す構成を推奨します。分割する場合も、参照するノードの文字を接続と一緒に持たせ、`connectionResolutionStatus: unresolved` を確定した関係として扱わないでください。位置や矢印先端方向は見た目の補助情報であり、未接続の線の相手先を確定しません。画像内の文字は指定時にOCRで補いますが、LLMで意味を補完しません。参考PNGもPOIの対応範囲に限られ、元資料の完全な再現ではありません。[業務フローのデモPPTX](APIDocs/office2md/examples/powerpoint-rag-flow/input.pptx) と [実変換Markdown](APIDocs/office2md/examples/powerpoint-rag-flow/output/document.md) で確認できます。

## Excelの表・本文・数式で維持するルール

`BorderTables` はセルの上下左右の罫線を境界集合へ変換します。隣接セルの片側にだけ線がある場合も利用し、結合セルを一つの区画として扱います。複数の閉じた区画が連結し、外接範囲を過不足なく埋め、外枠が閉じている候補を通常表の起点にします。最上段に無罫線セルが連続していても、同段の罫線付き区画と、外周が閉じ横にも分割された下段格子から範囲を確定できる場合は、欠けた範囲を同じ表の位置として認識します。表の左端だけでなく、通常列の右に続くマトリックスの角も対象です。隣接する二つの表が区切りなく接続していれば一表として扱います。欠けたセルが空なら `TABLE_OPEN_TOP_CELL`、文字列なら `TABLE_OPEN_TOP_NOTE` を記録し、後者の文字は表の値に入れず表直前の注記へ出します。右端の無罫線欠けも、上段に罫線付き・非空の横結合見出しがあり、下段の閉じた分割格子で範囲を確定できる場合は対象です。その根拠がない右端だけの欠けや、数式・数値が置かれた欠けは推測せず、罫線のない値だけから表を新設しません。図形の線、画面のグリッド線、テーブルスタイル、条件付き書式を罫線として評価しません。

上段の欠けと上下への罫線の延長を調べる際は、別の独立した閉じた領域の外周に属する線を区別します。例えば情報欄 `B1:D2` の直後に上段見出し `F3:H3`、下段格子 `B4:H6` がある場合、情報欄の下辺を主表の左上の罫線と誤認せず、空行なしで別々の表として検出します。独立した閉じた領域に属さない線や、欠けた外枠を無条件に無視することはありません。

`TableExpansion` は、通常表と開始行・終了行が同じ横並びの表をまとめ、同じ行範囲にある左右の表示値を列として取り込みます。通常表の内部列は空でも保持し、表同士や値までの空列は省きます。行範囲の異なる表を境界にして所有範囲を分けるため、一つの値を複数表へ重複出力しません。通常表が一つもない値だけの範囲から表を作ることはありません。

Excelの名前付き範囲は、罫線表を検出・展開した後でのみ参照します。表全体と一致する名前は表の直前に `**名前**` として出力します。一表の中に重ならない名前付き範囲が複数あり、全行を覆う列帯または全列を覆う行帯として安全に分割できる場合は、それぞれ別表にして名前を添えます。名前が重なる、分割線を結合セルがまたぐ、動的な式や外部参照を使うなど、境界を確定できない場合は元の表を維持します。名前の式は評価しません。

`NamedTableRanges` は未定義名を含む式や壊れた参照を、その名前の範囲候補から外して変換を続けます。POIの `XSSFName.isDeleted()` は内部で数式を解析するため、名前を列挙した直後に呼ばないでください。単一の絶対セル範囲・対象シートであることを確認した後、名前単位の例外処理内で削除参照を判定します。これにより、例えば `LOCAL_YEAR_FORMAT` を解決できない名前が混ざっていても、ブック全体を `INVALID_WORKBOOK` にせず、通常の本文・表・数式キャッシュを保持します。`ExcelMarkdownServiceTest` で未定義名・入れ子の式・隠し名・削除参照・有効な表名の併存を検証します。

実結合でなくても、横に並ぶ区画の外枠と上下線が閉じ、中の縦線だけがない場合は見た目上の結合セルとして扱います。値を全角空白で連結して左端へ置き、続くMarkdown列を空欄にします。`TABLE_EXPANDED` と `TABLE_VISUAL_MERGE_FLATTENED` はこの変換を示します。検出できない値は本文へ残します。`BORDER_NOT_TABLE` はシートの罫線範囲に対する診断であり、未採用の囲み枠すべてに個別の警告を生成するものではありません。検出した罫線表では、先頭の表示行は直接塗りつぶしが設定されたセルを1つ以上含めばヘッダーとみなします。2行目以降は、検出した表の表示対象セル（縦結合の続きセルを除く）がすべて直接塗りつぶされている行だけ、連続するヘッダーに追加します。色は同じでなくてもかまいません。部分的な塗りの行に達した時点でヘッダーは終わり、その行と後続行は明細です。無罫線の角を伴う確定済み格子では、最上段の罫線付き・非空セルを塗りなしでも1段のヘッダーにします。次段を見出しへ含めるのは、無罫線の角が表の左端にあり上段に横結合見出しがある場合など、見出し構造を確認できるときだけです。さらに縦結合が下段へ続き、その段に横結合された下位ラベルがあれば、確認できる段まで延長します。欠けが表の途中にあるだけで後続行の意味が曖昧なら、最上段のみを見出しとして後続行を明細に残します。結合見出しの幅は固定せず、実際の結合範囲外へ語を広げません。縦結合の語は重複させません。複数行なら各出力列に属する文字を上から ` / ` で連結し、Markdownが表現できる1行のヘッダーにします。いずれの条件にも当たらず先頭行に直接セル塗りがなければ、空のヘッダーを生成して元の行をすべて明細に残します。`report.json` の表ブロックの `header` は `fill-color`、`matrix-grid`、`empty-generated` のいずれかです。`headerSourceRows` には採用した元行を1始まりの行番号配列で記録し、空ヘッダーの場合は空配列にします。全行の表示対象セルを直接塗りつぶした表では全行がヘッダーになり、明細は残りません。明細行の一部だけに色が付いた場合は明細として残ります。Excelテーブル定義、条件付き書式、テーブルスタイルの見た目の色は判定に使いません。

例えば1行目の `商品 | 数量 | 単価` が全列色付きで、直後の `りんご | 2 | 100` は左端の「りんご」だけ色付き、3行目の `みかん | 3 | 80` は無色の場合、`headerSourceRows` は `[1]` です。Markdownでは2行目も3行目も明細になります。白色・自動色の塗りは色付きとみなしません。

```markdown
| 商品 | 数量 | 単価 |
| --- | --- | --- |
| りんご | 2 | 100 |
| みかん | 3 | 80 |
```

明示的な結合セルでは、先頭セルに保存された外周罫線を結合範囲の外周へ適用して表を判定します。結合見出しの途中セルに個別の罫線がなくても、その下の格子とつながる表を検出できます。結合に属さないセルの欠けた罫線は補いません。

上段の結合見出しの直下が見出しか最初の明細かは、同じ罫線・結合構造なら一意に決まりません。推定した行は `report.json` の `headerSourceRows` で確認できます。

列の畳み込みは、検出した表のすべての表示行で、同じ隣接列の範囲がそれぞれ明示的に横結合されているときだけ行います。例えば全行で `A:B` が結合されていれば、A・Bを1つのMarkdown列にします。1行でも結合幅・位置が異なればA・Bを別列として残し、1行ヘッダーの `A1:B1=連絡先` は両列へ継承して、区別が必要なら `連絡先（A列）`・`連絡先（B列）` のように元列を添えます。複数行ヘッダーでは結合した上位見出しを各子列へ継承し、`売上 / 2025年` のように階層を表します。値や見た目から「電話」「メール」などの列名は推測しません。畳まない明細の明示的な横・縦結合は、値を左上セルに一度だけ出し、元の結合範囲と共有関係を表に隣接するMarkdown注記に残します。罫線から推定した見た目上の結合は、この列の畳み込みの根拠にしません。`report.json` の表ブロックでは `sourceColumns` が元の物理列を保持し、`sourceColumnSpans` の各要素は出力Markdown列に対応する元列の範囲を1始まりの `first` / `last` で記録します。

本文と表は同じ `CellMarkdown` を通ります。取消線を除去してから太字・リンクを生成し、全削除されたリンクをURL補完で復活させません。数式結果にもセル全体の取消線を適用します。元の文字列と表示形式の位置対応が失われる場合は、取消線を安全に除去できる文字列を優先します。削除内容や未検証のURLを診断メッセージへ追加しないでください。

**すべての数式を未評価のまま扱うことが、外部参照を取得しないための制約です。** `DataFormatter` は日本語ロケール・キャッシュ利用で構成し、`FormulaEvaluator` を渡しません。

- キャッシュがあれば、古い値やエラーもそのまま表示する。キャッシュ不足を再計算で補わない。
- `.xlsx` のキャッシュ欠落時はエスケープした式を残し、`FORMULA_CACHE_MISSING` を記録する。`.xls` では欠落を確実に区別できない場合がある。
- `IMPORTRANGE`、`IMPORTXML`、`WEBSERVICE` など、未知・入れ子を含め関数名を問わず実行しない。関数名の禁止リストだけに安全性を依存させない。
- 式全体が `IMAGE(...)` の場合は未対応表示にする。入れ子の式も評価せず、外部画像参照のMarkdownを生成しない。
- `HYPERLINK` は確定する文字列リテラルだけを構文解析する。通常のセル・図形リンクもURI文字列として扱い、変換中はアクセスしない。

外部ブック・データ接続を更新する処理や、数式結果を取得するHTTPクライアントを変換コアへ追加しないでください。画像はブックに埋め込まれたバイト列だけを扱います。元ファイルをExcel等で開いた際の再計算・通信は、そのアプリの動作であり、この変換で元数式を無効化しているわけではありません。

## 画像・図形・図形内文字

Excelでは `DrawingExtractor` の形式別分岐がDrawingML（`.xlsx`）またはEscher（`.xls`）を読み、`DrawingScene.Item` へ渡します。左上アンカーの行・列が非表示の場合も除外します。位置不明はシート末尾へ送り、診断を残します。

Excel・Word・PowerPointでは、共通の座標で重なりを確認できる画像同士、画像と図形・テキストボックス、表・セルと描画要素を、保存された重なり順で1枚のPNGへ合成します。画像内の赤枠と、画像から一部はみ出す注釈の両方を対象にし、図形全体が収まるようキャンバスを広げ、拡張領域の背景だけを透明にします。図形の塗り・線・文字は保持します。合成に使った元画像・図形を単独のアセットやMarkdown画像参照として重複出力しません。離れた図形や端が接するだけの図形は、重なりによる合成の対象外です。図形文字と確認できた接続、表とセル本文はMarkdownに残します。

その他のExcel参考画像は、明示された最上位グループと、保存済み接続または保存IDがない場合の一意な線端・図形境界の接触でつながる図を単位にします。入れ子グループの子要素も同じ画像へ描きます。画像や表・セルとの重なりで合成するものを除き、近さ・横並び・線の交差だけでは図をまとめません。重なる表・セルは SheetCellLayer で塗り・罫線・取消線除去後の文字を描き、セル本文と表はMarkdownにも保持します。図形文字と接続を本文へ出し、図の左上アンカーに沿って通常のセル本文・表の間へ配置します。表と重なる図は最後に重なる表の直後です。`.xlsx` は保存された `stCxn` / `endCxn` を優先します。`.xls` は接続先IDを取得できないため `XLS_CONNECTION_UNSUPPORTED` を記録しますが、一意な線端接触は補完対象です。

Wordは一つの `wp:inline` / `wp:anchor`、図形グループ・描画キャンバスの中の画像と図形を扱います。別の `wp:anchor` でも、同一段落内で上下・左右の `relativeFrom` が一致し、両軸に数値の `posOffset` がある場合は、共通座標へ移して画像との重なりを判定します。段落をまたぐアンカーや行内画像のページ位置、揃え指定からの実位置は推測しません。保存済み改ページを跨ぐ要素、`layoutInCell` の条件が異なるアンカー、`allowOverlap=false` も個別に保持します。図形文字・接続・参考画像は、その描画が属する本文位置に出力します。DrawingMLの保存済み接続先だけを読み、VMLの線の接続関係は推測せず未解決として残します。未対応の基本形状も読み取れる文字・IDをノードとして残し、画像へ描けなくても保存済み接続を解決できます。対応する折れ線・曲線コネクターは DrawingPresetGeometry による標準形状を描画し、未対応の経路は近似と警告にします。本文・表の変換ルールは変更しません。 固定浮動表の保存済み数値位置・列幅・exact行高が揃う場合は表内の比較可能な浮動描画と合成し、表をMarkdownにも保持します。自動組版が必要な位置は推測せず、理由をreportへ残します。

Wordのコネクター自身が持つ文字は「接続線 … の文字」として本文へ出し、その接続の `edges[]` にも `type / text / x / y / width / height` を加えます。近くの独立したテキストボックスは接続のラベルへ結び付けません。

Excel・Wordは共有の `DiagramGraph` で、図形文字を `図中の項目:`、接続を `接続関係:` の通常テキストのラベルの下へMarkdownで出し、Excelは `drawing`、Wordは `diagram` ブロックの `nodes / edges` に構造を残します。形式別の処理が表示対象だけのノードと保存済み接続先を渡し、共有処理は近い文字を分岐条件に結び付けたり、配置から意味を補完したりしません。IDはExcelではシート、Wordでは描画ブロック内で有効なので、`section / range` と組み合わせてください。参照先・向きを確認できない接続は「接続関係不明」と `DIAGRAM_CONNECTION_UNRESOLVED` を残します。接続の `arrowheadDirectionAlongLine / connectionResolutionStatus / connectionResolutionReason / connectionResolutionExplanation` と端点記号の方向判定はPowerPointと同じルールを使います。`positionOnSlide / arrowheadPointsToward` はスライド座標を持つPowerPointだけのフィールドです。

参考画像の前には「参考画像（図形）：」「参考画像（接続図）：」などの説明見出しを付けません。接続がない図の「図形間の接続情報はありません。配置から順序や関係を推測していません。」という説明文も出しません。図形文字・接続関係・不明な接続・JSONの構造情報は保持します。

参考画像と添付リンクのaltは、`DiagramMetadata` が生成する `type / text / x / y / width / height` の6項目を基本とするJSONです。合成画像には構成要素の `sourceIds` も付けます。PowerPointと同じ規則でMarkdownの構文になる文字を保護し、同じ内容を `blocks[].metadata` に格納します。原点・単位・回転角のフィールドは出力しません。座標はpt、Excelではシート左上、Wordは通常は描画オブジェクト内のローカル座標です。Wordの別アンカーを合成した場合は、保存された共通基準に対する数値オフセットと子要素の変形を適用します（page/pageならページ基準）。Wordの本文配置指定は図の `placement` 文字列として別に残し、未保存のページ位置や段落をまたぐ実ページを推測しません。変形後の外接矩形は描画余白やストロークを含まず、位置不明は `null` にしてPNG描画用の仮座標を流用しません。

元の埋め込み画像は、合成画像に含まれる場合を除き、個別のassetとMarkdown参照を出力します。混合図では配置確認用の参考画像にも含むことがあります。対応する画像の切り抜き・回転・反転を適用し、可視領域を安全に準備できない画像は原本添付と警告を残してOCRしません。保存済みの説明とOCRテキストは分けて出し、参考図形PNGと合成PNGはOCRしません。合成でもOCR対象は元画像の可視処理済みバイト列であり、同一文書内の同じ可視画像は注釈が違ってもOCR結果を共有します。シート全体やWordのページ組版は再現しません。

合成画像は `assets[].sourceKind: "compositeImage"` と `blocks[].type: "compositeImage"` で識別します。ブロックは `path: "images/image-NNNN.png"`、合成範囲の `metadata`、元画像ごとの `sourceImages[]` を持ちます。各元画像には `sha256 / sizeBytes / contentType / metadata / ocr` を記録し、OCRの状態は `sourceImages[].ocr.status` で確認できます。対応する図形ブロックは画像パスを重複させず、同じ `section / range` と `metadata.sourceIds` で合成画像ブロックへ対応づけます。既存の `embeddedImage` と `renderedDiagram` の形式は変更しません。 画像を含まない表と図形の合成では sourceImages は空配列です。Excelの合成には metadata.cellRanges を追加します。

Wordの `WordDrawings` はDrawingML/VMLを読み、全段落の除去済み文字を本文とJSONへ残します。図形内文字の本文出力はプレーンテキストで、太字装飾やハイパーリンク先は保持しません。リンクの表示文字は残ります。通常の本文・表の太字・リンクの扱いは変わりません。図形PNGの文字は先頭の代表書式を使う簡易描画です。混在書式・独自余白・文字だけの回転は近似として警告します。共有の `NativeDrawingRenderer` を通してExcelと同じ基本図形描画を使います。未対応のグラフ・SmartArt・OLEなどを外部取得や別アプリ実行で補完しません。PowerPointもグラフ・SmartArt・数式オブジェクトの忠実な描画は対象外です。

Excelの詳細な図形文字は次の3段階で扱います。Wordは上記の代表書式を共有Java2Dの描画モデルへ渡します。

| 段階 | 変更時の注意 |
| --- | --- |
| `DrawingText.readContent` | 取消線の実効書式を先に判定する。残すRunの色・フォント・下線・字間、Paragraphの配置・余白・間隔、Contentの上下配置・折返し・縮小率・文字回転を解決する |
| `DrawingTextLayout` | フォントを使って行を計測し、明示改行・空段落・段落別配置を保つ。保存済み縮小率を上限に、必要なら枠へ収まるまで追加縮小する |
| `DrawingScene` | 図形内余白と、図形・グループの座標変換を適用する。幾何形状と文字の回転・反転を混同しない |

座標・文字サイズ・字間は内部ではポイント単位、Runの色は透明度を含む `Color` です。行間にはポイント指定と割合指定があり、同じ値として扱わないでください。通常の文字色や配置に一律の近似警告を付けず、解釈できない指定だけを `Content.approximations` へ追加します。

実際のRunを表示できる利用可能な元フォントを優先します。不足時は同梱のNoto Sans/Serif・Regular/Boldへ置換します。[フォントの出典・ライセンス](../functions/office2md/src/main/resources/fonts/noto/README.md) と4フォントを配布物に含めてください。Markdown本文の表示フォントは閲覧側が決めます。

Excelとは異なる組版なので、フォント置換後の字幅・改行位置の完全一致は保証しません。縦書きの組版、WordArt、箇条書き記号、特殊な文字効果、文字だけを正立させる指定、文字に合わせた図形枠の拡張は近似または未対応です。`vert270` は横書きの文字枠を270度回転して扱います。Excelの安全な図形内リンクはMarkdown側へ出力し、参考画像内のクリック領域にはしません。

すべての形式で描画バッファは画素数を検査してから確保し、1枚ずつ保存・解放します。シート・スライド数、読み取り項目数、表セル数、画像配置数、図形数の上限は既定で `0`（制限なし）で、正の値を明示した場合だけ適用します。件数比較には `ConversionLimits.exceeds` を使い、容量・画素数・深さの上限と混同しないでください。表の展開は空セルでも容量上限に収まるか事前に検査します。共有Java2Dの文字レイアウトには図形ごとの文字数・Run数・段落数・縮小試算を含む行数の固定上限があり、超過は `DRAWING_TEXT_LIMIT` で失敗させます。数値は [上限の説明](../functions/office2md/docs/usage.md#上限) と実装を参照してください。

## 成果物・HTTP・Queueの境界

`ConversionWorkspace` が出力ファイル名、SHA-256とバイト比較による同一カテゴリ内の重複排除、件数・バイト数の上限、診断を管理します。入力由来のシート名・画像名を出力パスに使いません。上限超過を警告へ落として途中成果物を成功扱いにする変更は避けてください。

`report.json` は `specVersion: 1` です。接続情報は `arrowheadDirectionAlongLine / connectionResolutionStatus / connectionResolutionReason / connectionResolutionExplanation` を使います。Queue依頼本文の `version` は独立した仕様です。`source.format` は入力拡張子、`sectionKind` は `sheet` / `slide` / `document`、`sectionCount` は出力したセクション数です。診断やブロックの `section` は形式別の位置名です。`blocks` は元の位置・範囲との対応を持ち、ExcelではMarkdown行番号も記録し、表には元の行列番号・ヘッダー判定・結合範囲・出力列ごとの `sourceColumnSpans` を付けます。無罫線の角にある文字列を表の前に示す注記は `type: text` と `noteKind: unbordered-top-note`、明細の結合範囲を示す注記は `type: text` と `noteKind: body-merge` を持ちます。名前付き範囲を採用した表には `definedNames`、分割した表には元範囲の `sourceTableRange` を付けます。PowerPoint・Wordの `diagram` ブロックとExcelの `drawing` ブロックは `nodes / edges`、参考画像があれば `path / metadata` を持ちます。添付ファイルにも `path / metadata` を付けます。`assets` はファイルのパス・MIME・サイズ・SHA-256です。フィールドは形式とブロック種別ごとに読み取ってください。レポート形式を変える場合はUIとQueueの成果物取得も確認します。

- 同期HTTPは `OfficeMarkdownService.convert` の結果を `ConversionResult.zipBytes()` でZIP化する。最終レスポンスは上限付きのメモリーバッファで、HTTPストリーミングではない。
- HTTPからの非同期受付は入力と状態を保存してからQueueへ送る。直接Queueも同じ `AzureJobService.process` と変換コアへ入る。
- QueueはBlobリースで同じジョブの配送を直列化し、正規化した依頼が一致するか確認する。完了済みジョブを別の内容で上書きしない。
- `AzureJobStore` は試行ごとに成果物を個別Blobへ保存する。`/result` はMarkdownを返す。すべて保存できた試行だけを成功状態へ公開し、保存途中のBlobを結果一覧へ混ぜない。ZIPは取得要求時に作る。
- 入力はダウンロード中、完成成果物は保存時のETagに対して検査する。再試行をまたいで同じ入力Blobを差し替えてよいという意味ではない。

Queue JSONは [ConversionJobRequest](../functions/office2md/src/main/java/com/convertx2x/office2md/jobs/ConversionJobRequest.java) が検証し、Storageは [BlobStorageProfiles](../functions/office2md/src/main/java/com/convertx2x/office2md/jobs/BlobStorageProfiles.java) の入力用・出力用登録名で解決します。依頼側から任意URLや資格情報を受け取りません。登録名の分離とStorage側の実権限は別です。HTTPのホストキーもStorageの資格情報とは異なります。プロトコル・保存先・再送手順は [直接Queue投入](../functions/office2md/docs/direct-queue.md) に集約しています。

`RuntimeServices` はコアを共有し、非同期サービスを必要時に生成します。Storage設定の有無だけでなく、FunctionsホストがJava起動前に読むQueue接続別名・無効化フラグも必要です。[起動・設定スクリプト](../functions/office2md/scripts/async_settings.py) の導出処理と [設定手順](../functions/office2md/docs/usage.md#非同期の設定と直接queue投入) を合わせて変更してください。

## 変更箇所と対応テスト

新しい挙動は入口ごとに実装せず、責務を持つコアへ追加します。既存のXLSX/XLS共通ケース、元値の保持、取消線・外部取得の禁止、上限と清掃を確認してからHTTP/Queueへ通します。

| 変更したい内容 | 主に触る箇所 | 対応テスト |
| --- | --- | --- |
| 共通の形式選択、メタデータ・設定互換 | `OfficeMarkdownService`、`AppConfig` | [OfficeMarkdownServiceTest](../functions/office2md/src/test/java/com/convertx2x/office2md/conversion/OfficeMarkdownServiceTest.java) |
| Wordの構造・履歴・番号・脚注・図形 | `word` パッケージ | [WordMarkdownConverterTest](../functions/office2md/src/test/java/com/convertx2x/office2md/word/WordMarkdownConverterTest.java) |
| `.doc` の段落・表・改ページ・フィールド・リンク・除外文字・番号定義 | `LegacyWordMarkdownConverter`、`LegacyWordInline` | [LegacyWordMarkdownConverterTest](../functions/office2md/src/test/java/com/convertx2x/office2md/word/LegacyWordMarkdownConverterTest.java)、[LegacyWordInlineTest](../functions/office2md/src/test/java/com/convertx2x/office2md/word/LegacyWordInlineTest.java) |
| `.ppt` のタイトル・本文・表・画像・接続の推定・非表示スライド・コンテナー検査 | `LegacyPowerPointMarkdownConverter`、`BinarySlideDialect` | [LegacyPowerPointMarkdownConverterTest](../functions/office2md/src/test/java/com/convertx2x/office2md/presentation/LegacyPowerPointMarkdownConverterTest.java) |
| PowerPoint共通の読み順・図形文字・接続・参考PNG・JSON・座標・取消線と、PPTXの外部参照 | `SlideMarkdownReader`、`OoxmlSlideDialect` ほか `presentation` パッケージ | [PowerPointMarkdownConverterTest](../functions/office2md/src/test/java/com/convertx2x/office2md/presentation/PowerPointMarkdownConverterTest.java)、[PresentationConnectionsTest](../functions/office2md/src/test/java/com/convertx2x/office2md/presentation/PresentationConnectionsTest.java) |
| PowerPointの参考PNG・合成PNGの行送り | `SpacedParagraph`、`PowerPointLineSpacing`、`PptFontDrawFactory` | [PowerPointLineSpacingTest](../functions/office2md/src/test/java/com/convertx2x/office2md/presentation/PowerPointLineSpacingTest.java) |
| Excel・Wordの図形文字・接続・参考PNG・JSON・外接矩形 | 形式別図形抽出、共有描画処理 | [ExcelDrawingAltTextTest](../functions/office2md/src/test/java/com/convertx2x/office2md/drawing/ExcelDrawingAltTextTest.java)、[WordMarkdownConverterTest](../functions/office2md/src/test/java/com/convertx2x/office2md/word/WordMarkdownConverterTest.java) |
| 表検出・左右展開・結合・読み順 | `BorderTables`、`TableExpansion`、`MergedRanges`、`ExcelMarkdownService` | [TableExpansionTest](../functions/office2md/src/test/java/com/convertx2x/office2md/conversion/TableExpansionTest.java)、[ExcelMarkdownServiceTest](../functions/office2md/src/test/java/com/convertx2x/office2md/conversion/ExcelMarkdownServiceTest.java) |
| 表示形式・太字・リンク・取消線 | `CellMarkdown`、`Markdown` | 同上の表示値・書式・リンク・削除優先ケース |
| 数式処理・外部参照 | `CellMarkdown`、ブック読み込み | [ExternalFormulaIsolationTest](../functions/office2md/src/test/java/com/convertx2x/office2md/conversion/ExternalFormulaIsolationTest.java) |
| 画像形式・図形種類・グループ・配置 | `DrawingExtractor`、`DrawingScene`、`SheetCoordinates` | [DrawingExtractorTest](../functions/office2md/src/test/java/com/convertx2x/office2md/drawing/DrawingExtractorTest.java) |
| 図形文字の書式継承・抽出 | `DrawingText` | [DrawingTextPropertiesTest](../functions/office2md/src/test/java/com/convertx2x/office2md/drawing/DrawingTextPropertiesTest.java) |
| 図形文字の配置・改行・縮小 | `DrawingTextLayout` | [DrawingTextLayoutTest](../functions/office2md/src/test/java/com/convertx2x/office2md/drawing/DrawingTextLayoutTest.java) |
| 成果物・上限・一時ファイル | `ConversionWorkspace`、`ConversionResult`、`ConversionLimits`、`AppConfig` | コア・描画テストの上限、ZIP内容、清掃ケース |
| HTTP契約・設定・非同期の有効化 | `ConversionFunctions`、設定と起動スクリプト | [ConversionFunctionsTest](../functions/office2md/src/test/java/com/convertx2x/office2md/ConversionFunctionsTest.java)、[test_settings_scripts.py](../functions/office2md/scripts/test_settings_scripts.py) |
| Queue契約・再試行・Storage | `ConversionJobRequest`、`AzureJobService`、`AzureJobStore` | [jobs配下のテスト](../functions/office2md/src/test/java/com/convertx2x/office2md/jobs/)、[非同期E2E](../functions/office2md/scripts/test_async_e2e.py) |
| Markdownプレビュー・OCR設定、画像取得、認証 | `playground/app.js`、`PlaygroundFunctions` | [ブラウザ検証](../functions/office2md/scripts/test_playground_browser.cjs) |

図形の試験では、取消線を削除した参照入力との画像一致、色・位置・寸法などを使います。異なるOSのフォントやJava2Dで生成したPNGとの無条件なバイト一致を前提にせず、Linuxでも日本語・フォント置換を確認してください。

## ローカルでの確認

ビルド・Java/Pythonテスト・Functionsの起動は [共通の作業手順](development.md) に従い、`functions/office2md` を作業ディレクトリにします。

`ExternalFormulaIsolationTest` は到達可能なループバックHTTPサーバーを立て、実変換中の取得要求が0件であることを確認します。インターネットやAzureへの接続は不要ですが、ローカルポートを使います。`AzureJobStoreIntegrationTest` は明示設定時だけ実Storage/Azuriteへ接続する試験なので、未設定によるskipを実接続の検証済みと扱わないでください。

Functionsホスト・Azuriteを含む試験、Playwrightでの画面検証は [開発・確認](../functions/office2md/docs/usage.md#開発確認) に従います。既存ビルドの使い回しで変更前のコードを検証しないよう、必要なpackageを先に実行します。

[包括サンプルと検証手順](../functions/office2md/samples/README.md)、[図形文字の比較用サンプル](../functions/office2md/samples/shape-text.md) を再生成して確認できます。期待結果を変える際は、`report.json` の `source.sha256` と入力ファイル、`assets` のSHA-256と各画像を照合し、Markdown・report・画像を同じ変換結果から取得してください。仕様変更と不具合修正を区別して記録します。

画像形式の正規化は `EmbeddedImagePreprocessor / VectorImageRasterizer` が担当します。PNG/JPEG、ImageIOで読み取れるGIF/BMP/DIB/TIFF、対応するSVG/EMF/WMFを可視PNGとして利用します。静的なSVGのみを扱い、スクリプト・DTD・外部リソースの読み込みを禁止します。対応外の加工は原本添付と警告へ戻します。仕様・実例は[合成対応README](../functions/office2md/docs/image-shape-composition/README.md)を参照してください。
