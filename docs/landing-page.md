# Landing page

The Spring Boot server serves the product landing page at `/` in both local and postgres profiles. Source files live in `ontology-server/src/main/resources/static/`; there is no Node build or third-party asset dependency.

## Design direction

The page introduces Cangling Ontology to developers building operational applications. A blue model explorer gives the abstract product a concrete geohazard example. A wide, asymmetric headline and supporting copy lead into the interactive model, followed by capabilities, a developer example, an honest roadmap, and a quickstart.

Tokens: ink `#172b4d`, muted text `#60718b`, action blue `#2863d9`, canvas `#f6f9fd`, white `#ffffff`, navy `#132d50`. System Avenir Next/Segoe UI provides headings and body copy; system monospace is reserved for code. CSS variables define the shared palette. Small colored object symbols distinguish types without replacing text labels.

The main visual is an explorable model rather than a generic dashboard image. Relationships are explicitly illustrative because relationship metadata has not shipped. Version publishing is a browser-only example, with visible feedback explaining that server data is unchanged. No invented customers, commercial plans, testimonials, or performance claims are included.

## Interactions

- Select a model node or explorer entry to inspect its properties.
- Filter the explorer; no-match searches have an explicit empty state.
- Switch the Object model, Versions, and API tabs with pointer or keyboard (Left/Right, Home/End).
- Publish the browser-only version example without making server requests.
- Open the native quickstart dialog, copy commands, or follow the README link.
- Use the collapsible navigation on narrow screens.

The native dialog handles focus trapping and Escape. Visible focus styles, semantic tabs, a skip link, reduced-motion support, and responsive layouts are provided. The page loads no external fonts, images, analytics, or scripts.

## Run and verify

Build and run the Java app as described in README. The default local profile does not need PostgreSQL to serve the page. A quick static preview can also be started from the repository root:

```bash
python3 -m http.server 4173 --directory ontology-server/src/main/resources/static
```

Open `http://localhost:4173`. This static preview does not implement metadata APIs.

Verification: JavaScript syntax check; desktop and narrow mobile browser review; object selection, search empty state, tab keyboard navigation, demo publishing, mobile navigation, quickstart dialog and clipboard interactions. The full Maven build passes 27 tests, including a new HTTP check that Spring Boot serves the landing page and all three assets without a database.

### 工作台与平台预览统一

真实工作台沿用首页的平台预览：左侧本体与对象导航、中央点阵模型画布、右侧对象定义。对象节点和连线来自当前项目的元数据接口，不使用首页示例数据；点击节点可查看属性和版本，关系页保留已发布端点版本与基数信息。节点采用稳定网格排列，模型较大或窄屏时画布内部滚动；900px 以下详情面板移到内容下方。顶部保留空间、项目与账户的紧凑切换栏，状态信息放在主内容底部。

### 模型画布交互

- 拖动对象节点调整位置，拖动画布空白处平移；鼠标滚轮以指针位置为中心缩放（40%～200%）。
- 工具栏提供放大、缩小与重置；重置恢复当前本体的默认节点排列及 100% 视图。
- 聚焦画布后用方向键平移，用 `+` / `-` 缩放；节点仍可通过键盘选中。
- 关系路径与标签随节点实时更新，包括自关联；未连接的对象不会生成虚构连线。
- 节点位置和视图按本体隔离，保存在当前页面内存中；对象切换、语言切换和模型刷新会保留，页面重新加载后恢复默认。不修改服务端模型定义。
- 几何测试覆盖缩放锚点、缩放边界和不同缩放比例下的节点移动；浏览器验证覆盖节点拖拽、平移、滚轮及按钮缩放、对象切换后的布局保留。
