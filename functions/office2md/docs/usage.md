# office2md

Excel（`.xlsx` / `.xls`）、Word（`.docx` / `.doc`）、PowerPoint（`.pptx` / `.ppt`）からMarkdown・画像・変換情報を取り出すJava 21のAzure Functionsアプリです。ブラウザ用の簡単なPlayground、同期HTTP、非同期Queueが同じ変換処理を使います。`functions/office2md` でビルド・起動します。任意で元の埋め込み画像をDocument Intelligenceへ送りOCRできます。

開発・保守向けの構成と変更箇所は [Officeの開発者ガイド](../../../docs/office2md.md)、環境構築・検証・デプロイは [共通の作業手順](../../../docs/development.md) を参照してください。このガイドはAPI・設定・変換ルールの利用手順です。

## ローカルで試す

Java 21 JDK、Python 3.10以上、Azure Functions Core Tools v4（`func`）を用意します。Mavenは同梱のWrapperを使います。

```sh
cd functions/office2md
cp local.settings.example.json local.settings.json
python3 scripts/run_local.py
```

WindowsのPowerShellでは次を使います。`local.settings.json` がすでにある場合はコピーを省略します。

```powershell
cd functions/office2md
Copy-Item local.settings.example.json local.settings.json
python scripts/run_local.py
```

起動スクリプトはWindowsでは `mvnw.cmd`、macOS/Linuxでは `mvnw` を選びます。Windowsの `func.cmd` と `func.exe` の両方に対応します。起動に失敗した場合は、処理名と `WinError` / `errno` または終了コードを表示します。接続設定や例外の本文は表示しません。

<http://localhost:7072/api/playground> を開き、Officeファイルと画像モードを選んで変換します。Markdownのプレビュー・ソース・警告を確認し、画像も含むZIPを保存できます。OCRモードはDocument Intelligenceの接続設定時だけ選べます。画面用のNode.js、npm、CDNは不要です。既存のビルドを使う場合は `--skip-build`、ポート変更は `--port 7082` を指定します。

Storage接続を設定しなければ同期だけが有効です。非同期を使う場合は、実行環境の `CONVERSION_STORAGE_CONNECTION_STRING` または `local.settings.json` の同名設定に接続文字列を設定して起動します。Azuriteなら、先にBlob・Queueサービスを起動し、値を `UseDevelopmentStorage=true` にします。接続文字列やキーをリポジトリに保存しないでください。

起動スクリプトは接続設定からQueueバインド用の別名 `CONVERSION_QUEUE_CONNECTION_STRING` と `AzureWebJobs.ProcessConversion.Disabled` / `AzureWebJobs.PoisonConversion.Disabled` を生成します。Javaの設定だけでは、Javaの起動前にAzure Functionsホストが読み込むQueueリスナーを無効にできません。Storageなしのときも、無効化したバインドを読み込めるよう別名にはエミュレーター形式の値を入れます。ローカルの `AzureWebJobsStorage` が空なら、非同期用Storageをホスト用にも使います。

[Wordサンプル](../samples/office-sample.docx)・[PowerPointサンプル](../samples/office-sample.pptx) と、文章・罫線表・書式・数式キャッシュ・画像・基本図形・グループと未対応時の警告をまとめて試す [包括テスト用Excel](../samples/full-feature.xlsx) を用意しています。[サンプルの内容と再生成・実HTTP/Queue検証手順](../samples/README.md) も参照してください。

## 出力と形式ごとのルール

同期HTTPの出力は `document.zip` です。画像がなくても `document.md` と `report.json` が入ります。Office2MDのPDF出力は廃止しました。


```text
document.md
report.json
images/image-0001.png     # Excel・Wordの貼り付け画像、または添付ファイル
images/diagram-0001.png   # Excel・Wordの個別図形、PPTXのスライド参考画像
```

Markdownからは `![画像](images/image-0001.png)` のような相対パスで参照します。ZIPを展開した後も、`document.md` と `images/` を同じ場所に置いて利用できます。


次のルールを形式ごとに適用します。ファイル別のルールJSONや範囲指定はありません。

| 項目 | Excel | Word | PowerPoint |
| --- | --- | --- | --- |
| 対応形式 | XLSX・XLS | DOCX・DOC（Word 97-2003） | PPTX・PPT（PowerPoint 97-2003） |
| 区切り・見出し | 表示シートごとに `# [シート名] シート` | 文書先頭と保存済み・明示改ページに `[page n]`。明示した見出し階層も保持 | 表示スライドごとに `[page n]`、続けてタイトルのH1 |
| 表 | 直接セル罫線から通常表を検出し、同じ行範囲の左右の値・表を取り込む | 罫線の有無によらず表オブジェクトを変換 | 罫線の有無によらず表オブジェクトを変換 |
| 本文の順序 | セル・ブロックの位置順 | 文書に保存された本文順 | タイトル、本文・表、図中の項目・接続関係、参考画像 |
| 追加の扱い | 保存済み数式結果のみ | 本文の挿入・削除履歴を反映、脚注・文末脚注を末尾へ | 図形文字・保存された接続を本文とJSONに残し、全体の参考画像を添える |
| 除外 | 非表示シート・行・列 | 削除履歴・移動元・非表示文字・コメント・ヘッダー／フッター | 非表示スライド・図形、発表者ノート、コメント、ヘッダー／フッター |

旧形式の `.doc` / `.ppt` は新形式と同じ処理で出力しますが、形式が保存しない情報があるため [旧形式（.doc / .ppt）の扱い](#legacy-formats) の違いがあります。

太字・HTTP/HTTPS/mailtoリンクを保持し、取消線の文字は装飾・リンク・画像altを生成する前に除去します。Word・PowerPointの箇条書きは保持し、自動番号は元の番号を優先します。番号をMarkdown閲覧側が振り直すのを避けるため、番号付き項目を文字列の接頭辞として出す場合があります。

Wordの変更履歴は挿入・移動先を残し、削除・移動元を除外します。削除された段落記号による段落連結や、結合セルの変更履歴から構造を復元する処理は対象外です。

PowerPointの `n` は元のスライド番号なので、非表示スライドを除外すると番号が飛ぶ場合があります。Wordは先頭を `[page 1]` とし、明示改ページ、段落の「改ページ前」、Wordが保存した最終レンダリング改ページを順に `[page 2]` 以降として出力します。変換時にページ組版は再計算しないため、保存されていない自動改ページの位置は追加しません。

Excelの検出した罫線表は、先頭行に直接塗りつぶしが設定されたセルを1つ以上含めばヘッダーにします。2行目以降は、表の表示対象セル（縦結合の続きセルを除く）がすべて直接塗りつぶされている行だけ連続するヘッダーに追加します。異なる色が混在していてもかまいません。一部だけ塗られた行は明細で、その後の行でも見出し判定を再開しません。白色・自動色の塗りは色付きとみなしません。最上段に連続する無罫線セルがあっても、右側の罫線付き区画と下段の閉じた格子で範囲を確定できる場合は、一表として扱います。その無罫線セルに文字列があれば表の直前に注記として出し、表の値や見出しには混ぜません。このような格子では、最上段の罫線付き・非空セルを塗りなしでも1段の見出しとします。左端の無罫線角と上段の横結合見出しなどで構造を確認できれば次段も見出しに含め、さらに縦結合の継続と下位の横結合ラベルを確認できれば後続の段へ延ばします。欠けが表の途中にあるだけで後続行の意味が曖昧な場合は、最上段のみを見出しにして後続行を明細に残します。結合幅は元の範囲に従い、範囲外の列へ語を広げず、縦結合の見出しも重複させません。各出力列に属する見出しを `売上 / 前半 / 1月` のように ` / ` で連結して、Markdownの1行のヘッダーに収めます。これらの条件がなく先頭行に直接セル塗りがなければ、空のヘッダーを補い、元の行をすべて明細として保持します。

明示的な結合セルでは、先頭セルの罫線を結合範囲の外周に適用して表を判定します。結合範囲外の罫線欠けは補いません。

Excelでは全表示行が同じ位置・幅で明示的に横結合された列範囲を1列に畳み、結合が一部の行だけなら元の列を保ちます。表全体に一致する名前付き範囲があれば、表の直前に名前を太字で出します。一表の内部に重ならない名前付き範囲が複数あり、安全な行帯・列帯へ分割できるときは別表に分けます。重複や結合セルをまたぐ分割は行わず、名前の式や外部参照は評価しません。Word・PowerPointの表は、明示ヘッダーがなければ空のヘッダーを補って元の全行を保持します。畳まない明示的な結合セルの明細はアンカーに値を一度だけ出し、続きは空欄にしたうえで元範囲を注記します。ネストした表や完全には表現できない構造は警告を確認してください。

画像はブック・文書に埋め込まれたものだけを扱います。各形式とも図形内の文字と確認できた接続関係をMarkdown本文に出し、JSONと確認用の画像を添えます。画像やaltを解釈しなくても図形文字を検索できます。

<a id="legacy-formats"></a>

### 旧形式（.doc / .ppt）の扱い

Word 97-2003の `.doc` とPowerPoint 97-2003の `.ppt` は、`.docx` / `.pptx` と同じMarkdown構造・`report.json`・上限で出力します。Markdownの組み立て、`[page n]` の区切り、表、番号付け、図の合成は新形式と共通の処理です。形式ごとの読み取りだけが異なり、次の違いがあります。

| 形式 | 出力する内容 | 新形式との違い |
| --- | --- | --- |
| `.ppt` | タイトル、本文、箇条書き、表、画像、図形の文字、接続関係、参考画像 | 接続線の接続先は保存情報を取得できないため、線端が図形の境界に接しているかで判定します。確定できない線は `DIAGRAM_CONNECTION_UNRESOLVED` になります。表にヘッダー行の指定がないため、空のヘッダー行の下に全行を出します。グラフなどのOLEオブジェクトは「埋め込みオブジェクト」として位置だけ残します。自動番号は一覧の開始番号だけを反映します |
| `.doc` | 本文、見出し、箇条書きと番号、表、太字、HYPERLINKフィールドのリンク、本文中の画像、改ページ | 見出しはスタイル名（`heading N` / `見出し N`）またはアウトラインレベルで判定します。脚注・文末脚注・テキストボックス・コメントは出力せず、内容がある場合は `LEGACY_WORD_CONTENT_OMITTED` を警告します。図形（オートシェイプ）は出力しません。`[page n]` は明示改ページと段落の「改ページ前」だけで区切ります。フィールドは実行せず保存済みの表示だけを使います |

拡張子と内容が一致しないファイル（`.docx` を `.doc` へ改名したものなど）、Word・PowerPoint 95以前の形式、マクロを含むファイルは415、暗号化ファイルは422になります。Word・PowerPoint 95以前の文書は97-2003形式または新形式で保存し直してください。

旧形式の自動テストは、Apache POIで生成した `.ppt` と、macOSの `textutil` で生成した `.doc` を使っています。`.doc` の見出しスタイル・番号付きリスト・隠し文字・フィールド・画像は生成したファイルに含められないため、解釈部分の単体テストで確認しています。Microsoft Officeで作成した実ファイルでの確認は未実施です。

### 図を検索できる文字で残す

図中の文字と接続は、それぞれ通常テキストのラベル `図中の項目:`、`接続関係:` の下に出力します。ラベルの末尾には半角コロンを付け、Markdownの見出しにはしません。本文・表の扱いはそのままに、画像をまとめる単位と配置を入力形式に合わせます。参考画像には説明見出しを付けず、JSONのaltを持つ画像参照を出します。接続がない図では接続の節と「図形間の接続情報はありません」という説明文を出しません。図形情報・確定した接続・不明な接続は保持します。

| 形式 | 参考画像の単位 | 本文への配置 |
| --- | --- | --- |
| Excel | 重なる画像・図形・表・セルを合成。その他は明示グループ、保存済み接続、または保存IDがない場合の一意な線端・図形境界の接触でつながる図。独立した図形は単独 | 図のアンカーに沿ってセル本文・表の間へ。表に重なる図は表の直後 |
| Word | 同一描画キャンバス、または比較可能な浮動アンカーの画像・図形を合成。保存位置・固定寸法を確定できる浮動表も対象 | 元の描画・表が属する本文位置 |
| PowerPoint | 同じスライドの重なる画像・図形・テキストボックス・表を合成。それ以外は接続・明示グループでまとまる図と独立した図形群 | 本文・表の後 |

Excel・Word・PowerPointで画像と図形・テキストボックスの重なりを確認できる場合は、画像内に収まる赤枠も、画像の外にはみ出す注釈も、元の重なり順で1枚のPNGへ合成します。はみ出した図形全体が収まるようキャンバスを広げ、拡張領域の背景だけを透明にします。図形の塗り・線・文字は保持します。合成した元画像と図形の単独アセット・Markdown画像参照は重複させません。図形の文字と確認できた接続は本文に残します。離れている図形や、端が接するだけの図形は重なりによる合成の対象外です。

Wordで別々の浮動オブジェクトを合成するのは、同一段落内で、上下・左右の座標基準が一致し、数値オフセットを持つ場合です。同一描画キャンバス内も対象です。別段落や行内画像のページ上の位置は推測せず、Wordのページ組版も行いません。保存されたページ区切りをまたぐもの、セル内配置の条件が異なるもの、重なりを禁止したアンカーも個別に保持します。

画像同士、画像と図形、表・セルと描画要素の重なりは視覚的な合成にだけ利用し、業務上の接続関係は追加しません。接続IDがない場合は、線端が軸に沿った図形の境界に一意に接触する場合だけ補完します。Excelの重なる表・セルは背景として描画し、本文・表のMarkdownも残します。表全体が描画上限を超える場合は周辺セルに絞り、局所範囲でも上限を超える場合は個別出力へ戻して理由を記録します。Wordのページ全体は組版・画像化しません。

各スライドは `[page n]` とH1の後に、通常の本文・表、通常テキストの「図中の項目:」「接続関係:」、参考画像の順で出力します。H2以降の見出しは追加しません。図形内の文字は太字・リンクを保ったMarkdown本文に残り、画像のaltを抽出しなくても検索できます。画像に重なる通常テキストボックスは合成PNGにも描画し、文字は通常本文へ1回だけ残します。接続先になった通常テキストボックスは図中の項目へまとめ、本文と二重に出力しません。関係のない本文・表は通常どおり残します。本文と表、および図中の項目はそれぞれ上→下・左→右の位置順です。

```md
図中の項目:

- shape-3（長方形）：申請
- shape-4（ひし形）：確認

接続関係:

- shape-5：shape-3「申請」 → shape-4「確認」
```

接続はまずコネクターに保存された接続先IDを使います。IDが欠ける端点だけ、線端が軸に沿った図形の境界に一意に接触している場合に補完します。`triangle / stealth / arrow` で向きを判定し、丸（●、`oval`）・ひし形（◆、`diamond`）は方向判定では矢印なしとして扱います。開始点が `oval`、終端が `triangle` なら `start-to-end`、両端が丸・ひし形なら `undirected` です。JSONの `startArrow / endArrow` には元の端点種類を残します。近くの文字、線の交差、図形内部の線端、複数図形に触れる曖昧な端点からは接続を生成しません。双方向と向きなしも区別します。未知の端点記号の `arrowheadDirectionAlongLine` は `unknown` とし、保存情報と線端接触のどちらでも確定できない場合は、本文に「接続関係不明」、レポートに `DIAGRAM_CONNECTION_UNRESOLVED` を残します。

PowerPointの図形と線は、スライドを縦横3等分した位置をMarkdown本文の自然な日本語にも残し、`nodes[] / edges[]` の `positionOnSlide` に `left-top`、`center-middle`、`right-bottom` などの9値で保存します。変形後の外接矩形の中心をスライド全体で判定し、中心がスライド外または取得できないときはJSONの `null` です。両端とも接続先IDが保存されず、片端だけに矢印のあるPowerPointの線は、見た目の矢印先端方向も本文と `edges[].arrowheadPointsToward` に記録します。値は上下左右と斜めを合わせた8方向（例: `right-bottom`）です。折れ線・曲線、長さゼロなど先端方向を確実に求められない場合、この値は `null` です。対象外の線には `arrowheadPointsToward` を付けません。位置・見た目の向きから接続先を推測しません。Word・Excelの図にはスライド位置と見た目の方向のフィールドを付けません。

Word・Excelの対応するDrawingML基本図形と折れ線・曲線コネクターを描画します。数値で保存された座標と標準プリセットを使い、独自の自由形状や未対応の加工は近似・警告になる場合があります。描画できない要素も、読み取れる文字・IDはノードとして残します。グラフ・SmartArtの内部構造を図形として展開する処理は行いません。

`report.json` の図形ブロックは、PowerPoint・Wordでは `type: "diagram"`、Excelでは `type: "drawing"` です。いずれも次の `nodes / edges` を持ちます。図形IDはExcelではシート内、Wordでは描画ブロック内、PowerPointではスライド内で有効です。全体では `section / range` と組み合わせて扱ってください。

| フィールド | 内容 |
| --- | --- |
| `nodes[]` | `id / type / text / x / y / width / height`。形状種類、取消線除去後の文字、変形後の外接矩形。PowerPointだけ `positionOnSlide` を追加 |
| `edges[]` | `id / startId / endId / startArrow / endArrow / arrowheadDirectionAlongLine / connectionResolutionStatus / connectionResolutionReason / connectionResolutionExplanation`。未解決の端点キーは省略。PowerPointだけ `positionOnSlide`、該当する未接続の片方向矢印だけ `arrowheadPointsToward` を追加 |
| `arrowheadDirectionAlongLine` | 線の保存された始点・終点に対する矢印の向き。`start-to-end / end-to-start / bidirectional / undirected / unknown` |
| `connectionResolutionStatus / connectionResolutionReason` | 接続関係の状態。`resolved` なら理由は空文字。`unresolved` なら `MISSING_ENDPOINT / TARGET_UNAVAILABLE / AMBIGUOUS_TARGET / UNKNOWN_ARROWHEAD` |
| `connectionResolutionExplanation` | 理由コードの日本語説明。`resolved` なら空文字 |
| `positionOnSlide / arrowheadPointsToward` | 前者は図形・線のスライド上の9区画。後者は未接続の片方向矢印が画面上で向く8方向。判定できない値は `null` |
| `fromId / toId` | 解決済みの片方向の接続だけに追加する、向きを反映した始点・終点 |
| `path / metadata` | 参考画像の相対パスと、そのaltと同じJSON。合成画像は別の `compositeImage` ブロックが `path` を持ち、同じ `section / range` と `metadata.sourceIds` で図形ブロックと対応づける |

Wordはコネクター自身が持つ文字を本文へ出し、該当する `edges[]` にも `type / text / x / y / width / height` を追加します。近くの独立した文字を接続のラベルへ割り当てる処理は行いません。

画像の `nodes[].text` には、読み取れる保存済みの説明を使います。保存済みの説明がなければ空文字です。任意の画像OCR結果はこの説明とは分け、画像参照の直後に通常テキストの `画像内の文字（OCR）:` を置き、その下へ本文として出します。図形の文字・説明の改行はJSON内で保持します。回転・反転・グループ変形・重なり順を反映し、合成画像に含まれる場合を除いて元画像の個別パスを残します。図形と混在する図では配置確認の参考画像にも含むことがあります。対応できない画像形式・加工は原本添付と警告にします。

PowerPointで重なる画像・図形・テキストボックス・表は、合成範囲を囲む透明背景のPNGにします。通常の参考画像は、合成に使った要素を除いて図のまとまりごとにスライド寸法のキャンバスへ描きます。1スライドから複数の参考画像が出る場合があります。合成画像には対応する矩形の切り抜き・回転・反転を処理済みのPNG/JPEG（対応形式からの正規化を含む）を使い、安全に準備できない形式・加工は原本添付と警告を残します。通常の参考画像は保存・継承された単色背景をテーマ参照も含めて反映し、背景指定がなければ白にします。画像・グラデーションなど未対応の背景は白へ置き換え、`UNSUPPORTED_SLIDE_BACKGROUND` を記録します。外部の背景画像は取得しません。参考画像・合成画像の中の文字は、文字サイズの1.2倍を基準に行を送ります。Windows版PowerPointのＭＳ ゴシックとNoto Sans JPで確かめた値で、行の高さが大きい書体ではPowerPointより行間が詰まって見える場合があります。

各形式の参考画像のaltは次の6項目を基本とするJSONです。同じ情報を `blocks[].metadata` にも出力します。合成画像には構成要素の `sourceIds` も付けます。PowerPointの通常の参考画像の `type` は「接続図」または「図形」、Excel・Wordのまとめた図と各形式の合成PNGは「図」で、`text` は空文字です。図形ごとの種類・文字は `nodes` にあります。Wordの単独図形・画像はaltにもその種類・文字を残します。下記はスライド寸法のキャンバスへ接続図を描いたPowerPointの例です。Excel・WordとPowerPointの合成PNGは、描画できた要素を囲む範囲になります。PowerPointの個別添付リンクのaltには `positionOnSlide` も付けます。回転角はJSONに含めません。

```md
![{"type":"接続図","text":"","x":0,"y":0,"width":960,"height":540}](images/diagram-0001.png)
```

右をXの正方向、下をYの正方向とし、単位はpt（1/72インチ）で固定します。原点・単位のフィールドは出力しません。原点は下記の形式別ルールで解釈してください。個別図形の寸法・文字は `nodes` にあり、参考画像のaltにはまとめ直しません。添付ファイルのリンクには個別の種類・文字・外接矩形のJSONを付けます。

Markdownから取得する場合はaltをそのまま `JSON.parse(alt)` に渡せます。文字中の角括弧・引用符・バックスラッシュなどは `\u005B`・`\u0022`・`\u005C` のようなJSONのUnicodeエスケープを使うため、Markdownのエスケープを別途解除する必要はありません。Excel・WordもこのJSON形式に統一しており、従来の日本語の説明文を解析する必要はありません。

RAGへの取り込みではシート・見出し・`[page n]` を区切りにし、図中の項目と接続関係を同じチャンクへ残すと関係を保てます。長いため分割する場合も、接続だけを切り離さず参照先の文字を含め、未解決の関係を確定情報として扱わないでください。図形の意味をLLMで補完しません。任意のOCRは元の埋め込み画像の文字だけを対象とします。[業務フローのデモPPTX](../../../docs/APIDocs/office2md/examples/powerpoint-rag-flow/input.pptx) と [実変換Markdown](../../../docs/APIDocs/office2md/examples/powerpoint-rag-flow/output/document.md) で確認できます。

### 図形の座標と順序

Excelはシート左上、PowerPointはスライド左上を原点とし、右向きをXの正方向、下向きをYの正方向にします。単位はpt（1/72インチ）、表示は小数3桁までです。座標・幅・高さは回転・反転・グループ変形後の外接矩形で、線の太さやPNGの描画余白を含みません。回転前の図形サイズや出力PNGのピクセル寸法とは異なります。Excelのシート座標はセルの幅・高さから計算するため、実際のExcel表示と丸めの差が出る場合があります。

Wordの数値座標は通常は描画オブジェクト内のローカル座標です。別の浮動オブジェクトを合成した場合は、共通の保存基準と数値オフセットを反映した座標を使います（上下・左右がpage基準ならページ基準のpt座標）。配置指定は図の `placement` 文字列として別に残します。ページ組版は実行せず、別段落の実ページや保存されていない絶対位置は推測しません。位置を読み取れない図形は座標・寸法を `null` にし、描画用の仮座標をメタデータへ流用しません。

Excelは図の位置を使い、本文との上下順を保ち、表と重なる図はその表の後へ置きます。Wordは本文XMLの順番です。PowerPointは本文・表の後に図中の項目と接続をまとめます。各図の配置は参考画像で確認できます。通常のMarkdownビューアーやPlaygroundは座標による自由配置を行いません。

### Excel固有の変換

- 表示シートを元の順序で出力し、`# [シート名] シート` をH1にします。本文からH2やタイトルを推測しません。非表示のシート・行・列は除外します。
- セルに直接設定された罫線から、外周と内部分割を確認できる矩形の通常表を最初に検出します。最上段の無罫線セルが連続して欠けても、同段の罫線付き区画と下段の閉じた分割格子で範囲を確定できれば同じ表に取り込みます。左端以外の角も対象です。空欄なら `TABLE_OPEN_TOP_CELL`、文字列なら `TABLE_OPEN_TOP_NOTE` を記録し、後者は表の直前の注記へ出します。右端の欠けも、上段に罫線付き・非空の横結合見出しがあり、下段の閉じた分割格子で範囲を確定できる場合は対象です。その根拠がない右端だけの欠けや数式・数値を含む欠けは推測しません。通常表がある行範囲では、その左右にある表示値と、開始行・終了行が同じ横並びの表を一つのMarkdown表へ取り込みます。間の空列は省きますが、元の罫線表内の空列は残します。隣接する二つの表に明確な区切りがなければ一表として扱い、罫線のない値だけから表を新規作成することはありません。
- 表の全表示行で同じ隣接列の範囲がそれぞれ明示的に横結合されていれば、その範囲を1つのMarkdown列に畳みます。1行でも異なる結合幅・位置なら元の列数を保ちます。この場合、明細の明示的な横・縦結合は左上の値を一度出し、続きは空欄にしたうえで、元の結合範囲と複数列・複数行で共有する意味を表に隣接する注記へ残します。外枠・上下線だけで中の縦線がない見た目上の結合は列を畳む根拠にしません。
- 元の列を保つ場合、1行ヘッダーで横結合された共通見出しは各列に継承します。同じ見出しだけでは列を区別できなければ、`連絡先（A列）`・`連絡先（B列）` のように元列を添えます。複数行ヘッダーは上位の結合見出しを子列に継承し、`売上 / 2025年` のように連結します。空欄や値から個別の列名を推測しません。`report.json` の表ブロックの `sourceColumns` は元の物理列を保ち、各出力列が対応する範囲は `sourceColumnSpans` の1始まりの `first` / `last` で確認できます。
- 検出した通常表では、先頭の表示行は直接塗りつぶしが設定されたセルを1つ以上含めばヘッダーとします。続く表示行は、表の表示対象セル（縦結合の続きセルを除く）がすべて直接塗りつぶされている間だけヘッダーへ追加します。部分的な塗りの行で見出しを終え、その行と後続行を明細にします。無罫線の角を持つ確定済み格子では、最上段の罫線付き・非空セルを1段のヘッダーにします。左端の無罫線角と上段の横結合見出しなど、構造的根拠がある場合だけ次段へ延ばします。縦結合の継続と下位の横結合ラベルを確認できれば後続の段へ延長します。途中の欠けだけでは次行を見出しと推測せず、明細に残します。結合幅を固定せず、横結合の語は元範囲の子列にだけ継承し、縦結合の語は重複させません。複数行なら各列の値を上から ` / ` で連結してMarkdownの単一ヘッダー行にします。いずれの条件もなく先頭行に直接セル塗りがなければ、空のヘッダーを生成して元の行はすべて明細として残します。`report.json` の表ブロックの `header` は `fill-color`、`matrix-grid` または `empty-generated` で、`headerSourceRows` は採用した元行の1始まりの行番号配列です（空ヘッダーは空配列）。すべての表示対象セルに直接塗りがある行だけが先頭から続けば、表はヘッダーのみになります。一部だけ塗った明細行は明細として保持します。Excelテーブル定義、条件付き書式、テーブルスタイルの見た目の色は判定しません。曖昧な罫線範囲は本文として残し、警告を記録します。
- 上段の結合見出しの直下が見出しか最初の明細かは、同じ罫線・結合構造なら一意に決まりません。推定した行は `report.json` の `headerSourceRows` で確認できます。
- 表の全範囲と一致する名前付き範囲は、表の直前に名前を太字で出します。内部の名前付き範囲が重ならない行帯・列帯に分かれ、結合セルを横切らず、安全に区切れる場合だけ一表を複数に分割します。動的な名前の式や外部参照は評価しません。未定義の名前を含む式や壊れた参照は表の範囲候補から外し、通常の本文・表・保存済み計算結果の変換を続けます。採用した名前は表ブロックの `definedNames`、分割元は `sourceTableRange` で確認できます。
- 太字・リッチテキストの太字、HTTP/HTTPS/mailtoリンクを保持します。取消線が付いた文字は削除し、削除内容は変換情報にも残しません。セル内改行は保持し、Markdownの記号やHTMLはエスケープします。
- 数式は保存済みの計算結果を使い、再計算しません。表示形式を日本語ロケールで適用します。`HYPERLINK` の固定文字列リンクは扱いますが、動的なリンク先は計算しません。
- 埋め込み画像は、対応する切り抜き・回転・反転を適用して使います。PNG/JPEGに加えGIF/BMP/DIB/TIFF・対応するSVG/EMF/WMFをPNGへ正規化します。複数フレーム画像は先頭だけを使用し、安全に描画できない形式・加工は警告と原本添付に戻します。画像同士や表・セルと重なる描画は合成し、表はMarkdownにも残します。
- 長方形・楕円・矢印・ひし形・フローチャート形状など、対応するDrawingMLプリセットとテキストボックスを描画します。折れ線・曲線コネクターも標準形状を反映します。グラフ・SmartArt・WordArt・自由形状の完全再現や、複雑な効果・ページ全体の組版は対象外です。

マクロを含むブック、マクロ有効形式・テンプレート、`.xlsb`、暗号化ファイルは対象外です。外部リンクの取得、外部画像のダウンロード、マクロの実行は行いません。図形内の文字も画像に含めます。Excelに保存されたフォント・サイズ・太字・斜体・文字色（RGB/テーマ色）・通常の下線・文字間隔、段落ごとの左右配置・行間・段落間隔・余白、上下配置・折り返し・縮小設定・文字の回転を反映します。取消線部分は描画前に除去します。利用可能な元フォントを優先し、必要に応じて同梱NotoのSans/Serif・Regular/Boldへ置き換えます。縦書きの組版、WordArt、箇条書き記号、文字だけを正立に保つ反転・回転、文字に合わせた図形枠の拡張などは近似または未対応として警告します。フォントの置換やExcelとは異なる組版処理により、完全に同じ字幅・改行位置を保証するものではありません。旧形式 `.xls` の数式では、保存済み計算結果が欠落しているかを確実に区別できない場合があります。

`report.json` は `specVersion: 1`、入力のファイル名・SHA-256、`sectionCount`・`sectionKind`、`warnings`、`information`、元の範囲と対応する `blocks`、出力画像のパス・種類・サイズ・SHA-256を持つ `assets` を含みます。図形ブロックには `nodes / edges`、参考画像があれば `path / metadata` があり、添付ファイルにも `path / metadata` を付けます。接続情報は `arrowheadDirectionAlongLine / connectionResolutionStatus / connectionResolutionReason / connectionResolutionExplanation` を使います。Queue依頼本文の `version` は別の仕様です。画面に表示しきれない内容もファイルから確認できます。

[図形内文字の比較用Excel](../samples/shape-text.xlsx) と [指定内容の一覧](../samples/shape-text.md) で、文字色・3×3の上下左右配置・段落別配置・余白・折り返し・行間・縮小などを確認できます。

Word・PowerPointの図形も対応する基本形状を描画します。Word図形の文字は本文とJSONにも残しますが、図形内の太字装飾・リンク先は保持せず、リンクの表示文字だけを残します。通常の本文・表の太字・リンクは保持します。図形PNGは代表書式を用いる簡易描画で、段落ごとの混在書式・独自余白・文字だけの回転は近似として警告します。合成に取り込まれない元画像は個別の参照として残し、対応する切り抜き・回転・反転を反映します。可視領域を安全に処理できない形式・加工は原本添付と警告を残し、OCR対象から除きます。グラフ、SmartArt、数式オブジェクトは未対応として警告し、外部データを取得して補完しません。参考画像にも対応要素だけを描画します。PowerPointの複雑な描画効果はPOIによる再現範囲に限られ、個々の見た目の差をすべて警告で検出するものではありません。PDF、マクロ有効形式・テンプレート、マクロを含むファイル、暗号化ファイル、Word・PowerPoint 95以前の形式は対象外です。旧形式の `.doc`・`.ppt` は[違いがあります](#legacy-formats)。

`sectionCount` は出力に含むExcelシート数・PowerPointスライド数、Wordでは出力文書数（通常1）です。`sectionKind` はそれぞれ `sheet` / `slide` / `document`、`source.format` は入力拡張子です。警告・ブロックの位置は `section` と `range` で記録します。

## 重なる視覚要素の合成

画像同士、画像と図形・テキストボックス、表・セルと重なる描画要素を、保存された位置・重なり順に基づいて合成します。合成した元画像・図形を単独の画像として重複出力しません。文字・表はMarkdownにも保持します。端が接するだけの要素はまとめず、画像の透明画素を使った重なり判定は行いません。

Excelは重なる検出済み表全体、または表の外で重なるセル・結合セルの塗り・罫線・文字を描きます。PowerPointは表と通常本文をMarkdownにも出します。Wordの別浮動アンカーは同一段落・同じ保存済み改ページ区間・共通座標基準・数値位置が必要です。Wordの表は保存済み浮動位置・固定列幅・exact行高・比較可能な表内アンカー等の条件が揃うものを対象にし、自動組版が必要な本文・表の実ページ位置は推測しません。

画像のない「表＋図形」も `compositeImage` になり、`sourceImages: []` です。Excelでは含めたセル範囲を `metadata.cellRanges` に残します。OCRは元画像の可視領域のみで、表・セル・図形には実行しません。SVGは静的な内容に限り、スクリプト・外部参照・DTDなどを拒否します。詳しい対応範囲と変更点は[合成対応README](image-shape-composition/README.md)を参照してください。

## 数式と外部参照

変換処理は、関数名によらずすべての数式を再計算しません。POIの `FormulaEvaluator` を使わず、[保存済み計算結果を読む設定](https://poi.apache.org/apidocs/dev/org/apache/poi/ss/usermodel/DataFormatter.html#setUseCachedValuesForFormulaCells-boolean-)で表示値を取り出します。`IMPORTRANGE`、`IMPORTXML`、`IMPORTHTML`、`IMPORTDATA`、`IMPORTFEED`、`WEBSERVICE` なども、未知の関数や入れ子の式も同じ扱いです。ブック内のURLや外部ブック参照を取得せず、欠落した値を外部取得で補完することもありません。

| 入力 | 出力時の扱い |
| --- | --- |
| 保存済み計算結果がある数式 | 保存済みの値を表示。古い値やエラーも更新しない |
| 計算結果がない `.xlsx` の数式 | エスケープした数式文字列を残し、`FORMULA_CACHE_MISSING` を記録 |
| セルの式全体が `IMAGE(...)` | 画像を取得せず、未対応の表示と `CELL_IMAGE_UNSUPPORTED` を記録 |
| 固定URLの `HYPERLINK` / セルや図形のリンク | 許可されたHTTP/HTTPS/mailtoリンクを保持。変換中はアクセスしない |
| 動的な `HYPERLINK` のリンク先 | 計算せず、表示文字と警告を残す |
| 外部画像や外部データ接続 | ダウンロード・更新しない。画像として取り出すのはブックに埋め込まれたデータのみ |

Playgroundも数式を実行せず、画像は変換結果に含まれるファイルだけを表示します。通常のリンクはユーザーがクリックしたときに開きます。同期HTTPと非同期Queueでこの方針は共通です。Queue・Blobへの通信は管理者が設定したStorage接続で行います。

元ファイルをOfficeやGoogleの各アプリで開いた際の再計算・外部アクセスは、そのアプリ側の動作です。この変換処理は元ファイルの数式を削除・無効化するものではありません。WordのフィールドやPowerPointの外部リンクも更新せず、保存済みの表示だけを扱います。

## 画像OCR

| `imageMode` | 動作 |
| --- | --- |
| `ignore`（既定） | 画像を `images/` に保存し、Markdownの画像パスを残す。位置を確認できる画像と図形の重なりは合成画像へまとめる。OCR通信をしない |
| `ocr` | 画像パスを残したまま、元画像の可視領域をDocument Intelligenceへ送り、画像参照の直後へ通常テキストの「画像内の文字（OCR）:」と読み取った文字を挿入する |

設定があってもモードを指定しなければOCRしません。図形を描画した参考PNGは対象外です。ネイティブの本文・表・図形文字と接続情報は今までどおり抽出します。これは画像内の文字を補う機能で、OCRした図の意味や線の接続、画像内の表の構造は推測しません。

| 環境変数 | 値 |
| --- | --- |
| `DOCUMENT_INTELLIGENCE_ENDPOINT` | 配置したDocument IntelligenceリソースのHTTPSエンドポイント（例 `https://YOUR_RESOURCE.cognitiveservices.azure.com/`） |
| `DOCUMENT_INTELLIGENCE_KEY` | リソースのAPIキー。Functionsアプリ設定やKey Vault参照で管理し、依頼本文へ入れない |
| `DOCUMENT_INTELLIGENCE_TIMEOUT_SECONDS` | 画像1件の送信・待機の上限。既定60秒、1〜180秒 |

ENDPOINTとKEYの両方を設定するとOCRを選択できます。未設定で `ocr` を指定すると `503 OCR_NOT_CONFIGURED` です。接続設定の有無は匿名のcapabilitiesに `ocrEnabled` と `supportedImageModes` で公開しますが、エンドポイントとキーは公開しません。設定済みは疎通確認済みを意味しません。

同一文書の同じ可視画像はOCR結果を共有します。注釈が異なる合成画像を生成しても、OCRは合成前の元画像の可視領域に対して実行するため、そのバイト列が同じなら結果を共有します。合成PNG自体、描画した表・セル・図形文字にはOCRしません。切り抜き・回転等が違って画像バイト列が変われば別画像として扱います。円形・独自形状のマスク、透明化等の効果、古いWordのVML画像など、可視領域を安全に処理できない形式・加工はOCRをスキップして画像参照と警告を残します。OCR成功で文字がなければ画像参照だけ、失敗・タイムアウト時は画像参照と警告を残してOffice変換を継続します。利用側は `report.json` の `blocks[].ocr.status`（合成画像では `blocks[].sourceImages[].ocr.status`）と警告で補完漏れを判定してください。状態は `notRequested`, `succeeded`, `noText`, `skipped`, `failed` です。

Azureの `prebuilt-read`（API `2024-11-30`）を使用します。画像をこの外部サービスへ送るため、別途利用料金・通信時間が発生します。処理画像が多い場合は非同期を使い、Functions全体の実行時間と `CONVERSION_MAX_IMAGES` 等の上限も設定してください。閉域利用時はDocument Intelligence側のPrivate Endpoint・DNS・Functions側の経路を配置環境で設定します。文書内のURL、リンク画像、外部数式へアクセスする挙動は追加しません。

出力例（画像位置の抜粋）：

```markdown
前の本文

![画像のメタデータ](images/image-0001.png)

画像内の文字（OCR）:

申請番号：A-123
承認済み

後の本文
```

`report.json` の `imageMode` に依頼モード、画像assetの `sourceKind` に `embeddedImage`・`renderedDiagram`・`compositeImage` を記録します。合成画像ブロックは `type: "compositeImage"`、`path: "images/image-NNNN.png"`、合成範囲の `metadata` を持ち、`sourceImages[]` に元画像の `sha256 / sizeBytes / contentType / metadata / ocr` を保持します。既存の単独画像と参考図形の形式は変わりません。PowerPointの単独画像は周囲の本文と上からの順序で出し、グループや接続に属する画像は図と一緒に出します。Excelの表に重なる画像は表の直後です。同期・非同期HTTPとQueueで同じ動作です。旧 `output=pdf` / `outputFormat: "pdf"` は拒否します。

## HTTP API

既定のルート接頭辞は `/api` です。Playgroundと `/api/capabilities` は匿名で取得できます。それ以外はFunction認証で、Azure上では `x-functions-key` ヘッダーにFunction Appのホストキーを渡します。複数のFunctionにまたがる非同期処理には、アプリ全体で利用できるホストキーを使います。

| メソッド・パス | 内容 |
| --- | --- |
| `POST /api/convert?filename=sample.xlsx` | Officeファイルの生バイト列を受け、ZIPを返す。`&imageMode=ocr` で元画像のOCR文字を補完 |
| `POST /api/jobs?filename=sample.xlsx` | 非同期を登録。`&imageMode=ocr` で元画像をOCR。202と `job` / `statusUrl`、`Retry-After` を返す |
| `GET /api/jobs/{id}` | `queued` → `running` → `succeeded` / `failed` を確認 |
| `GET /api/jobs/{id}/result` | `document.md` |
| `GET /api/jobs/{id}/report` | 完成した `report.json` |
| `GET /api/jobs/{id}/images/{assetName}` | 完成した結果に含まれる画像・添付ファイル1件 |
| `GET /api/jobs/{id}/archive` | 完成した成果物から、その場でZIPを生成 |
| `GET /api/capabilities` | `asyncEnabled`、対応拡張子・出力形式、設定された11種類の上限 |

```sh
curl --fail-with-body \
  -H 'Content-Type: application/octet-stream' \
  --data-binary @sample.xlsx \
  'http://localhost:7072/api/convert?filename=sample.xlsx' \
  -o document.zip
```

OCRする場合は `?filename=sample.xlsx&imageMode=ocr` としてZIPに保存します。非同期では同じ `imageMode=ocr` を `/api/jobs` に付けます。省略時はOCRしません。画像のファイルと参照はどちらも残り、図形と合成した画像は合成結果を参照します。

`filename` には入力と一致する拡張子を指定します。省略時の名前は従来の `workbook.xlsx` のため、Word・PowerPointでは必ず指定してください。`multipart/form-data` やJSONではなく、`application/octet-stream` でファイル本体を送ります。出力形式以外にページや幅、変換ルールなどのオプションはありません。同期レスポンスには `X-Section-Count` と `X-Warning-Count` が付きます。失敗時は成功した成果物の代わりにHTTPエラーと `error.code` / `error.message` を返します。

非同期の成功状態には `resultUrl`、`reportUrl`、`archiveUrl`、`assetsBaseUrl` が加わります。`assetsBaseUrl` は `/api/jobs/{id}/images/` を指します。返されたURLを使い、各取得リクエストにも認証ヘッダーを付けます。Blobの保存場所や資格情報はHTTP状態APIに含めません。保存するのはMarkdown・変換情報・画像の各ファイルで、ZIPを常時保存しません。非同期が無効ならジョブAPIは503を返します。

PlaygroundはキーをURLやブラウザストレージに保存せず、結果URLの同一オリジンとジョブのパスを検証します。Markdownプレビューは生成される基本構文に限定し、入力HTMLを実行せず、外部画像を取得しません。Markdown表示は先頭20万文字、ブロック・表セルの合計1万件、警告一覧は300件までです。取得・展開は合計300 MiB、Markdown 20 MiB、report.json（変換情報）100 MiB、添付1件20 MiBを上限とし、サーバーの設定が小さければそちらを適用します。report.jsonの100 MiBは同期ZIP展開・非同期取得共通のPlayground上限です。API側はreport.jsonも成果物合計の容量上限で制限します。サーバー側で300 MiBを超える値を設定しても、Playgroundの取得・展開上限は300 MiBです。容量超過のエラーには、合計または対象ファイル名と、そのサイズ・上限を表示します。添付数に画面独自の固定上限はなく、サーバーで画像配置数と図形数の両方を制限した場合だけ、その合計を上限とします。ZIPの展開には `DecompressionStream` の `deflate-raw` に対応したブラウザが必要です。「待機を停止」は画面の通信を止める操作で、サーバージョブを取り消しません。

## 非同期の設定と直接Queue投入

制御用StorageにQueue `office2md-jobs` と同名の状態管理用Blobコンテナーを作ります。入力と成果物には、同じStorageまたは環境変数で登録した別Storageを指定できます。Queue JSONには接続文字列や任意URLを入れません。プロトコル、別Storageの設定、Java送信例は [直接Queue投入](../docs/direct-queue.md) を参照してください。

既存のAzure Function Appへ設定を反映する場合は、環境変数から次のスクリプトを実行できます。接続設定が空なら非同期を無効にし、既存の無関係なApp Settingsは保持します。

```sh
python3 scripts/configure_azure_async.py --resource-group YOUR_RESOURCE_GROUP --name YOUR_FUNCTION_APP
```

このスクリプトは既存のアプリを設定するだけで、Azureリソースの作成やコードのデプロイは行いません。Azure側のホスト用 `AzureWebJobsStorage` は別途有効な設定を用意します。接続設定を追加・削除するときはQueue用の別名と無効化フラグも一緒に更新してください。失敗したジョブ、入力、一時的な試行の成果物を含むBlobには、用途に合わせて保持期間を設定してください。

## Azureへ配置する

既存のLinux・Java 21・Functions v4のFunction Appへ配置します。Flex Consumptionでは、まずインスタンスメモリーを4,096 MB、HTTPのインスタンス当たり同時実行数を1に設定して確認する構成を想定しています。設定コマンドは [MicrosoftのFlex Consumption手順](https://learn.microsoft.com/en-us/azure/azure-functions/flex-consumption-how-to#set-http-concurrency-limits) に沿っています。

```sh
az functionapp scale config set --resource-group YOUR_RESOURCE_GROUP --name YOUR_FUNCTION_APP --instance-memory 4096
az functionapp scale config set --resource-group YOUR_RESOURCE_GROUP --name YOUR_FUNCTION_APP --trigger-type http --trigger-settings perInstanceConcurrency=1
```

Azure側に有効なホスト用Storage設定と `JAVA_OPTS=-Djava.awt.headless=true` を用意し、前節の `configure_azure_async.py` で接続設定とQueueリスナーの有効・無効を反映します。既存の `JAVA_OPTS` がある場合は、その内容を保持してheadless設定を加えてください。別Storageの登録や上限の変更も、必要に応じてApp Settingsに設定します。

Azure CLIへログインした状態で、Mavenが生成した配布用ディレクトリをCore Toolsで配置します。ソースディレクトリから直接publishせず、JAR・依存ライブラリ・生成された `function.json` が揃ったディレクトリを使います。

```sh
# functions/office2md で実行
./mvnw package
cd target/azure-functions/office2md-local
func azure functionapp publish YOUR_FUNCTION_APP --no-build
```

`--no-build` はコンパイル済みの配布物を使う指定です。公開方法とオプションは [Core Toolsのpublish手順](https://learn.microsoft.com/en-us/azure/azure-functions/functions-run-local#publish-to-azure) を参照してください。`local.settings.json` の設定を自動転送するオプションは付けていません。配置後はアプリの `/api/playground` を開き、ホストキーを入力して小さなExcelから確認します。ここに記載したコマンドは配置手順であり、このリポジトリでAzureへのデプロイやAzure実機検証を実行済みという意味ではありません。

## 上限

以下は1回の変換に対する設定です。シート・スライド数、読み取り項目数、表セル数、画像配置数、図形数は既定で無制限です。これら5種類は `0` で制限なし、正の整数で任意の上限を指定できます。既存の環境変数や `local.settings.json` に正の値があれば引き続き適用されるので、解除する場合は削除するか `0` に変更して再起動してください。旧名の設定も対象です。`GET /api/capabilities` も制限なしを `0` で返します。

件数制限は処理量の目安として設けていましたが、同じ画像の再配置など軽い処理まで止めるため、既定では適用しません。容量制限と、展開後の画素数・再帰の深さ・1図形の過大な文字レイアウトを抑える保護は維持します。圧縮されたOfficeファイルの容量だけでは、画像の展開メモリーや処理時間を判断できないためです。POIはOffice文書をメモリーに読み込み、HTTPのZIPレスポンスも上限付きのバイト配列として生成します。

1つのJavaプロセスでは変換を1件ずつ実行します。Queueのホスト設定も `batchSize=1`・動的同時実行無効です。ただしスケールアウトした別インスタンスは並列に動き、アプリ全体の同時実行数1や全ジョブのFIFO順序を保証するものではありません。

| 環境変数 | 既定値 | 対象 |
| --- | ---: | --- |
| `CONVERSION_MAX_INPUT_BYTES` | 104,857,600 | 入力100 MiB |
| `CONVERSION_MAX_SECTIONS` | 0（制限なし） | Excelのシート数／PowerPointのスライド数。Wordは1文書 |
| `CONVERSION_MAX_READ_ITEMS` | 0（制限なし） | Excelは実体セル数、Wordは本文・参照注のXML要素数（`.doc` は段落・Run数）、PowerPointは文字数＋段落・Run数 |
| `CONVERSION_MAX_TABLE_CELLS` | 0（制限なし） | 検出した表の展開セル合計 |
| `CONVERSION_MAX_MARKDOWN_BYTES` | 20,971,520 | UTF-8 Markdown |
| `CONVERSION_MAX_IMAGES` | 0（制限なし） | 貼り付け画像の配置数 |
| `CONVERSION_MAX_IMAGE_BYTES` | 20,971,520 | 画像・添付ファイル1件 |
| `CONVERSION_MAX_OUTPUT_BYTES` | 314,572,800 | 成果物合計と生成ZIP、それぞれ300 MiB |
| `CONVERSION_MAX_SHAPES` | 0（制限なし） | 図形の数 |
| `CONVERSION_MAX_GROUP_DEPTH` | 16 | 図形グループの深さ |
| `CONVERSION_MAX_IMAGE_PIXELS` | 20,000,000 | 描画画像の画素数 |

入力ファイルの既定上限は100 MiB、出力合計と生成ZIPはそれぞれ300 MiBです。Markdown・画像1件の容量と描画画素数は据え置いています。この設定は4 GiB環境ですべての資料を変換できる保証ではありません。Officeの展開後データ、画像デコード、ZIP生成で同時に使うメモリーは資料によって異なるため、実際の資料で確認してください。既に `CONVERSION_MAX_INPUT_BYTES` や `CONVERSION_MAX_OUTPUT_BYTES` を環境変数や `local.settings.json` に設定している場合はその値が優先されます。新しい既定値を使う場合は設定を削除するか、それぞれ `104857600` と `314572800` に変更し、Functionsを再起動してください。

容量・画素数・グループ階層は正の整数を指定します。表セル数を無制限にしても、空セルだけでMarkdownまたは成果物の容量を超える表は展開前に `MARKDOWN_BYTES_LIMIT` で停止します。画像配置・図形のいずれかが無制限なら、合算した添付ファイル数にも件数上限を設けません。成果物合計の容量制限は引き続き適用します。

Excel・Wordで使う共有Java2Dの図形文字レイアウトには追加の固定上限があります。1図形につき20万文字・2万書式区間・1万段落まで、縮小の試算を含む行レイアウトは合計2万行までです。Word XMLの入れ子も128階層までです。過大な文字レイアウトや再帰で実行環境を使い尽くさないための保護で、超過時は切り捨てず `413 DRAWING_TEXT_LIMIT` / `DOCUMENT_DEPTH_LIMIT` / `GROUP_DEPTH_LIMIT` を返します。PowerPointの文書全体の読み取り件数は、任意に `CONVERSION_MAX_READ_ITEMS` を設定した場合だけ制限します。

HTTPタイムアウトに収まることをファイルサイズだけで判定する機能はありません。時間のかかる資料は非同期を使い、実際の資料で時間とメモリーを確認してください。

## excel2mdからの移行

プロジェクトは `functions/office2md`、Javaパッケージは `com.convertx2x.office2md`、共通入口は `OfficeMarkdownService` に変わりました。配布先は `target/azure-functions/office2md-local`、Queueと状態コンテナーは `office2md-jobs` です。Azureの既存リソースや旧Queue内の依頼を自動移行する処理はありません。旧ワーカーで処理を完了させてから送信先を切り替えるか、新しいジョブIDで新Queueへ依頼してください。

現在の結果は `specVersion: 1` の `report.json` を返します。件数は `sectionCount`、位置は `section`、HTTPヘッダーは `X-Section-Count` を使います。Queue依頼JSONの `version` はreportの仕様番号とは別です。

上限の環境変数は `CONVERSION_MAX_SECTIONS` と `CONVERSION_MAX_READ_ITEMS` に一般化しました。従来の `CONVERSION_MAX_SHEETS` / `CONVERSION_MAX_READ_CELLS` も別名として使え、新旧両方を設定した場合は新しい名前を優先します。他の接続・上限設定は共通です。

## 開発・確認

```sh
./mvnw test
python3 -m unittest discover -s scripts -p 'test_*.py'
```

`ExternalFormulaIsolationTest` は、テストが所有する到達可能なループバックHTTPサーバを数式の参照先に指定し、実際にExcelを変換して取得リクエストが0件であることを確認します。保存済み値、未計算の式、入れ子の `IMAGE`、通常のリンクの扱いも検証します。インターネットへの接続は不要ですが、テスト中のローカルポートの利用は必要です。

実際のFunctionsホストとAzuriteを使う非同期E2Eは、macOS/Linuxで次のコマンドから明示的に実行します。Java 21・`func`・`azurite` がPATHに必要です。テスト専用のStorageアカウントと入力を生成し、HTTP・直接Queue投入・別Storage・重複配送・成果物を確認します。Azureクラウドへの接続は不要です。

```sh
./mvnw package
python3 scripts/test_async_e2e.py
```

既定ポートはFunctionsが7073、Azuriteが12200/12201/12202です。`--port` / `--blob-port` / `--queue-port` / `--table-port` で変更できます。終了時に起動プロセスと一時ファイルを片付けます。ログ・成果物を残す場合は `--keep-artifacts` を付けます。このE2Eは通常のunittest discoveryでは起動しません。

画面の検証はPlaywrightを利用する開発用スクリプトです。実行環境に `playwright` と対応するChromiumが必要で、製品の配信ファイルには含まれません。既存のChromeを使う場合は `PLAYWRIGHT_CHANNEL=chrome` を指定します。

```sh
node scripts/test_playground_browser.cjs --out /tmp/office2md-browser
# 実ホストと sample.xlsx / sample.xls / sample.docx / sample.pptx でも確認
node scripts/test_playground_browser.cjs --base http://localhost:7072 --fixtures target/fixtures --out /tmp/office2md-live
```

既定では隔離したテストAPIで、同期・非同期のMarkdown ZIP、画像モード選択と画像参照の保持、ZIP内パス、認証、HTML・外部画像の抑止、エラー、画面幅を確認します。`./mvnw test` は日本語の `target/fixtures/sample.xlsx` と `sample.xls` も生成します。Word・PowerPoint用の `sample.docx` / `sample.pptx` は [生成手順](../samples/README.md#wordpowerpointを試す) で用意します。起動済みのローカルホストに `--base` とこのディレクトリを指定すると、実APIで変換し、スクリーンショット・ZIP・JSON形式の検証レポートを指定先に保存します。Storageが有効なら非同期も確認します。これはローカル検証で、Azure上の動作確認を代替しません。

## ライセンス

このプロジェクトのコードは [MIT License](../LICENSE) です。Apache POIなどの依存ライブラリには各ライブラリのライセンスが適用されます。同梱のNoto Sans CJK JP / Noto Serif CJK JP（Regular・Bold）はSIL Open Font License 1.1です。[フォントの出典・ライセンス](../src/main/resources/fonts/noto/README.md) と原文・SHA-256をJARにも含めています。依存関係の補足は [NOTICE](../NOTICE.md) を参照してください。Playgroundは独自のHTML/CSS/JavaScriptで、外部のMarkdown・ZIPライブラリやWebフォントを含みません。

## Managed Identity・結果通知・保持期間

接続文字列に加えて、制御用Storageの `CONVERSION_STORAGE__blobServiceUri`・`CONVERSION_STORAGE__queueServiceUri` と任意の `__clientId` でManaged Identityを使えます。入力・出力の登録先にも `CONVERSION_INPUT_STORAGE_<ALIAS>__blobServiceUri` / `CONVERSION_OUTPUT_STORAGE_<ALIAS>__blobServiceUri` を使えます。同じ登録で接続文字列とMIを混在させません。

`CONVERSION_CREATE_RESOURCES=false` はコンテナー・Queueの自動作成を省略します。必要なリソースは配置前に用意してください。結果Queueは事前登録し、version 2の `notification.queue` で選択します。通知の送信待ちは永続化し、重複通知をeventIdで識別できます。

`CONVERSION_RESULT_RETENTION_DAYS`・`CONVERSION_STATE_RETENTION_DAYS` は既定0（自動削除無効）です。状態保持を有効にする場合は、結果保持も有効にし、それより長く設定します。期限切れ結果は清掃後に `410 JOB_RESULT_EXPIRED` になります。未完了のHTTP受付が残った場合も、保持設定に従って期限切れとして処理します。通常のQueue待ち・実行中のジョブを期限切れ成果物として削除しません。

結果通知先または保持を設定すると5分ごとのメンテナンス実行が発生します。未設定では定期処理は無効です。ホスト認証・RBAC・閉域DNS・保持と重複判定の関係・利用側の版照合は[共通の配置・運用手順](../../../docs/development.md#8-managed-identity閉域storage結果通知)、JSONの拡張は[直接Queueのversion 2](direct-queue.md#version-2画像ocr入力版付加情報結果通知)を参照してください。

### 単独配布時のライセンス同梱

この機能のディレクトリだけで `./mvnw clean package` を実行できます。
依存JARの版・SHA-256とライセンス原文を検証し、不足や変更がある場合はビルドを失敗させます。
生成する `target/azure-functions/<functionAppName>/` には、`LICENSE`、`NOTICE.md`、
`THIRD-PARTY-NOTICES.txt` と `licenses/` が同梱されます。アプリケーションJARの
`META-INF/` にも同じ通知を収録しています。配布時はこれらと `lib/` を残してください。

ソースを単独配布するときは、このディレクトリ内の `third-party/` とフォントのライセンスを含めて配布してください。
依存関係の原文・出典・ハッシュは [third-party/java](../third-party/java/SOURCE.md) にあります。
