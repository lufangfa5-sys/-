<<<<<<< HEAD
# Java Glass Reader 1.0.2

Windows 11 x64 本地悬浮小说阅读器。安装包和便携目录都附带 Java 运行时。安装时运行 MSI，使用便携版本时直接打开目录中的 JavaGlassReader.exe。

## 使用

- 点击「导入小说」或按 **Ctrl + O**，选择 TXT 或 EPUB。导入 TXT 时可预览并切换编码。
- 在「书架」搜索、排序或打开书籍。移出书架时可以保留或删除书库副本。导入前的文件始终保留。
- 在「目录」跳章，或用 **Ctrl + [ / ]** 切换章节。**← / →** 和 **Page Up / Down** 翻页。滚动模式支持滚轮和方向键。点击底部进度条可跳到全书任意位置。
- 打开「设置」，分别调整窗口边栏、阅读背景和文字的不透明度，以及字体亮度、字号、行距、段距和阅读宽度。拖动顶栏移动窗口，拖动窗口边缘缩放。
- 打开小说后点击「全透明」或按 **Ctrl + T**，只显示正文和右下角的「下一章」。将鼠标移到正文区域即可用滚轮上下阅读。按 **Esc** 或 **Ctrl + Alt + G** 恢复阅读界面。
- 从「⋯」开启鼠标穿透。**Ctrl + Alt + G** 恢复窗口和鼠标，**Ctrl + Alt + H** 隐藏或显示窗口。**Ctrl + - / =** 调整阅读背景不透明度。
- 在 TXT 正文内定位到新章起点，从「⋯」选择「在此处划分 TXT 章节」。

数据默认位于 **%LOCALAPPDATA%\JavaGlassReader**。该目录包含 SQLite 书库、设置、阅读位置、原始文件副本、解析后正文和日志。正文按章节保存为 UTF-16BE，阅读位置以 UTF-16 代码单元偏移保存，以便从超长章节中按需取文本。

EPUB 以文字小说为主，按书籍声明的阅读顺序和目录提取内容，使用统一阅读排版。合规 XHTML 采用流式解析，容错 HTML 解析的单个文档上限为 32 MiB。

## 开发与验证

需要 Windows x64、JDK 17 和 Maven。生成 MSI 还需要 WiX 3 的 candle.exe 和 light.exe。可以传入 WiX 二进制工具目录，也可以将工具放入 PATH。打包产物位于 target 下的 windows 时间戳目录。

~~~powershell
mvn javafx:run
mvn test
mvn '-Dglassreader.desktopTest=true' '-DargLine=-Xmx192m' test
.\package-windows.ps1 -WixDirectory 'D:\tools\wix3'
.\package-windows.ps1 -PortableOnly
~~~

测试包括 TXT 编码和分章、EPUB 2 NCX、EPUB 3 Navigation、书库副本管理、进度恢复，以及 100 万至 2,000 万字的合成 TXT 和 EPUB。Windows 桌面集成测试检查透明窗口、独立不透明度、置顶、翻页和鼠标穿透的窗口样式。
=======
>>>>>>> origin/main

