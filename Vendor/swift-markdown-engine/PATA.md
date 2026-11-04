# Pata 使用的编辑器源码

- 上游：<https://github.com/nodes-app/swift-markdown-engine>
- 基线：`0.15.0`，提交 `f762ab7ec17472e6d3f3b652b97c747e507c66ec`。
- 保留上游 `Package.swift`、`LICENSE`、`Sources/` 和已有 `Tests/`；其余上游仓库文件未复制。
- Pata 通过根 `Package.swift` 的本地包引用构建此目录，普通 `swift test` 和应用构建均使用同一份修复。
- 本目录的 `Package.resolved` 将独立运行的上游测试固定到 Pata 已使用的 SwiftMath 版本。

## 本地修改

`Sources/MarkdownEngine/Styling/MarkdownStyler+Tables.swift`：表格图片缓存按最近使用顺序主动淘汰，预计位图预算为 64 MiB，单张上限为 16 MiB，保留 2048 项数量上限。超过单张上限的表格不进入全局图片缓存，并设置 `NSImage.cacheMode = .never`。绘制时跳过当前裁剪区域以外的单元格。

`Sources/MarkdownEngine/Renderer/WideTableOverlay.swift`：横向滚动表格使用系统 `CATiledLayer`，按 512 × 512 像素的小块提供可见内容，关闭分块淡入。关闭 `NSImageView` 的整图图层更新路径，通过原有绘制闭包提供内容；表格尺寸、滚动和点击进入源码编辑的行为保持不变。

另清理上游 `Services/WikiLinkService.swift` 的文件末尾空行和 `Styling/MarkdownASTStyler.swift` 的注释末尾空格，仅调整空白格式。

预算按 2x Retina、RGBA 每像素 4 字节、每行 64 字节对齐估算。它不代表应用总内存上限，也不涵盖当前文本视图持有的图片及 AppKit 绘制内存。缓存键保持精确宽度、正文、主题和扩展配置，避免改变表格换行或样式。

升级时先比较这两个文件与上游基线，再迁移本地修改并运行已有表格缓存、换行、窗口缩放测试。另需用真实长表验证横纵滚动、连续缩放及切换笔记后的内存；仅限制全局缓存不足以限制 AppKit 的整图画布。上游修复满足相同行为后，可以恢复远程依赖。
