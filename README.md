# lxj阅读

一款面向最新 Android 手机（Android 15+ / `arm64-v8a`）的**纯离线、零联网权限、无广告遥测**多格式本地文档阅读器。

设计目标：**回归纯粹的本地文档阅读体验，从系统权限层杜绝一切联网、追踪与隐私泄露风险。**

---

## 核心特性一览

### 1. 极致隐私与安全设计
- **内核级零联网**：`AndroidManifest.xml` 中**不声明任何网络权限**（显式移除 `INTERNET`、`ACCESS_NETWORK_STATE`、`ACCESS_WIFI_STATE`、`AD_ID` 等），Android 系统直接禁止应用发起任何网络连接。
- **构建期隐私门禁**：内置 Gradle `verifyPrivacyManifest` 任务，每次编译打包自动审计合并后的 `AndroidManifest.xml`，一旦发现任何第三方库隐式注入网络、广告或全盘存储权限，或未关闭云备份，直接阻断构建。
- **零全盘存储权限**：不申请 `MANAGE_EXTERNAL_STORAGE`，不扫描手机文件，仅通过系统文件选择器（SAF）或外部应用主动分享/打开传入文档。
- **零 WebView 渲染**：全部文档均使用原生 Jetpack Compose / Android Canvas 渲染，自动拦截 Markdown/文档中的远程图片（杜绝外链追踪像素），零 JS 执行面。
- **超链接二次确认**：点击文档中的任意外部链接均先弹窗展示完整原始网址，由用户核对并确认后再交由系统外部浏览器打开（支持仅复制链接）。
- **关闭自动云备份**：配置 `android:allowBackup="false"` 与全域排除的 `data_extraction_rules.xml`，防止阅读记录、书签与本地文档缓存被同步至云端。
- **零追踪、零静默上报**：无广告 SDK、无统计埋点、无崩溃自动上报。
- **实时隐私自检页**：设置页直接调用系统 `PackageManager` 实时校验并展示当前应用实际声明的网络权限数（`0`）与全盘存储权限数（`0`）。

---

### 2. 支持的文档格式

| 类别 | 支持扩展名 | 解析与渲染方式 | 备注 |
| :--- | :--- | :--- | :--- |
| **PDF** | `.pdf` | Android 15 原生 `PdfRenderer` + PDFBox-Android（仅用于目录大纲） | 高清原样渲染 |
| **Microsoft Word** | `.doc`、`.docx` | Apache POI（HWPF / XWPF）+ OOXML 增强兼容解析 | 支持老版二进制与新版格式 |
| **金山 WPS 文字** | `.wps` | 智能文件头嗅探（OOXML / OLE2 / RTF / 早期金山私有流兜底） | 尽力还原样式，早期私有流采用兼容模式提示 |
| **Microsoft Excel** | `.xls`、`.xlsx` | Apache POI（HSSF / XSSF）+ 自研四象限冻结窗格 Compose Canvas | 支持老版二进制与新版格式 |
| **金山 WPS 表格** | `.et` | 智能文件头嗅探（OOXML / OLE2 / 早期金山私有流兜底） | 支持常见 WPS 表格及公式缓存值展示 |
| **Markdown** | `.md`、`.markdown` | 纯原生 CommonMark + GFM 表格渲染 | 自动兼容 UTF-8 / GB18030 编码，拦截远程图片 |

> **说明**：本应用定位为轻量纯离线只读阅读器，**不支持打开带密码/加密保护的文档**（打开时会给出友好提示），也绝不修改您的原始文档文件。

---

### 3. 详细功能清单

#### 通用阅读能力
- **目录 / 大纲导航**：支持 PDF 书签大纲、Word / Markdown 标题层级树、Excel / `.et` 多工作表目录一键跳转。
- **文档内全文搜索**：关键词实时检索、结果高亮标注、支持上一个/下一个快速跳转（表格支持跨 Sheet 全文搜索）。
- **自动记忆阅读进度**：自动记录上次阅读页码、段落位置或所在工作表单元格，重新打开无缝续读。
- **纯本地书签**：严格只读不改动原文件，书签数据仅保存在本地私有 SQLite 数据库中，支持随时添加、跳转与删除。
- **多套阅读主题**：支持**跟随系统**、**浅色纸质**、**深色暗黑**、**暖色护眼**四种外观。
- **阅读辅助控制**：保持屏幕常亮、横竖屏方向锁定、双指缩放 / 字号比例调节。

#### PDF 专项体验
- **双翻页模式**：支持**连续垂直滚动**与**单页左右翻页**随时切换。
- **自动裁剪白边**：自动检测页面墨迹边界并裁剪多余页边距，显著放大手机小屏正文显示区域。
- **深色智能反色 & 护眼色调**：暗黑模式下采用柔和色相保留反色滤镜，护眼模式下叠加暖纸质色调。
- **长按选字与复制**：基于 Android 15 原生文本选择 API，长按即可选中文字复制，亦支持一键复制整页文本。
- **内外链支持**：支持 PDF 内部目录页跳转，外部超链接自动触发安全确认弹窗。

#### Excel / `.et` 表格专项体验
- **四象限冻结窗格画布**：自研高性能 Jetpack Compose Canvas 表格视图，原生尊重工作表自带冻结窗格，并提供一键**冻结首行 / 冻结首列**开关。
- **底部多 Sheet 切换**：底部工作表标签栏丝滑切换。
- **样式与公式还原**：保留合并单元格、单元格底色、字体加粗/斜体/颜色、边框对齐、列宽行高，并准确展示公式缓存计算结果（如金额、日期、百分比），兼容处理 WPS `DISPIMG` 标记。
- **列宽自适应 & 自由缩放**：支持双指缩放（`0.55x–2.5x`）与一键“列宽自适应”。
- **长单元格查看与复制**：点击任意单元格顶部即展示坐标（如 `B14`）与内容预览；点击展开或双击弹出全文详情框，可查看完整文本与只读原始公式，并支持一键复制单元格内容。

#### 微信直开与极简文件管理
- **直接打开微信文件**：支持在微信中点击文件后选择**“用其他应用打开”**（`ACTION_VIEW`）或**“发送/分享到 lxj阅读”**（`ACTION_SEND`），无需先手动保存到手机目录。内置文件头魔数嗅探，可准确识别微信无后缀 `content://` 临时文件与中文 URL 编码文件名。
- **私有沙盒自动缓存**：通过微信或系统选择器打开的文档会自动按 SHA-256 去重缓存一份本地副本到应用私有目录，确保后续在“最近阅读”中随时重新打开。
- **极简“最近阅读”首页**：支持按格式分组筛选（全部 / PDF / Word/WPS / 表格/ET / Markdown）、按文件名搜索、置顶/取消置顶；从列表移除单条文档时自动联动删除对应沙盒缓存，设置页提供缓存空间统计与**一键清空全部缓存**。

---

## 技术架构（Route C 分阶段演进）

本项目采用清晰解耦的模块化引擎架构（Route C）：

- **第一阶段（当前已交付完整可用版）**：
  - `AndroidPdfEngine`：Android 15 原生 `PdfRenderer` + `AutoCropAnalyzer` + `PDFBox-Android`（目录提取）
  - `PoiWordEngine`：Apache POI（HWPF / XWPF）+ OOXML 容错解析 + 早期金山 `.wps` / RTF 兼容提取器
  - `PoiSpreadsheetEngine`：Apache POI（HSSF / XSSF）+ 早期金山 `.et` 兼容提取器 + 自研 Compose Canvas 表格渲染
  - `NativeMarkdownEngine`：CommonMark + GFM Tables 纯原生 Compose 渲染
- **第二阶段预留插槽**：
  - 已抽象 `WordDocumentEngine` 接口与 `LibreOfficeKitWordEngineSlot`（`WordEngineRegistry`），后续如需进一步提升极复杂 `.doc` 的桌面级分页排版保真度，仅需将交叉编译的 `arm64-v8a` 版 `liblo-native-code.so` 放入 `app/src/main/jniLibs/arm64-v8a/` 即可无缝接入，无需改动 UI、书签或存储层。

---

## 安装与构建

### 直接安装（推荐）
前往本仓库的 [Releases 页面](https://github.com/lxjasd123/lxj-reader/releases) 下载最新 APK 安装包。
- **系统要求**：Android 15（API 35）及以上，`arm64-v8a` 架构手机。

### 从源码构建与验证
环境要求：JDK 21 + Android SDK API 35。

```bash
# 运行全部单元测试、构建期隐私门禁校验并打包 Debug APK
./gradlew testDebugUnitTest verifyPrivacyManifest assembleDebug
```

构建完成后，APK 位于：`app/build/outputs/apk/debug/app-debug.apk`。

---

## 开源组件致谢
- [Jetpack Compose & AndroidX](https://developer.android.com/jetpack/compose)
- [Apache POI](https://poi.apache.org/)
- [PDFBox-Android](https://github.com/TomRoush/PdfBox-Android)
- [commonmark-java](https://github.com/commonmark/commonmark-java)
- [Aalto XML](https://github.com/FasterXML/aalto-xml)

## 许可证
本项目基于 [MIT License](LICENSE) 开源。
