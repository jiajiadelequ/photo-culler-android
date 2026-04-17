# Photo Culler Android

`Photo Culler Android` 是一个面向 Android 本地使用场景的照片筛图工具，用于快速浏览 JPG 预览图、标记废片、复查待删除照片，并在确认后删除 JPG 及其匹配 RAW。

项目当前定位很明确：它不是完整图库，也不是修图工具，而是一个“手机端废片剔除工具”。

## 当前功能

- 通过系统目录选择器选择照片目录
- 递归扫描目录中的 `JPG/JPEG`
- 自动匹配同目录下同 stem 的 RAW
- 主界面单张大图预览
- 左右滑动切图
- 上一张 / 下一张按钮切图
- 标记删除当前照片
- 恢复当前已标记删除照片
- 预览区域灰色遮罩反馈
- 查看“已标记删除”子界面
- 缩略图多选
- 全选 / 取消全选
- 恢复已选择
- 删除已选择
- 长按缩略图查看大图预览
- 预览缓存与预读
- 会话恢复

## 文件支持

### 预览文件

- `.jpg`
- `.jpeg`

### 自动匹配 RAW

- `.3fr`
- `.arw`
- `.cr2`
- `.cr3`
- `.dcr`
- `.dng`
- `.erf`
- `.kdc`
- `.mos`
- `.mrw`
- `.nef`
- `.nrw`
- `.orf`
- `.pef`
- `.raf`
- `.raw`
- `.rw2`
- `.sr2`
- `.srf`
- `.x3f`

匹配规则为“同目录 + 同文件名 stem”。例如：

- `IMG_0001.jpg`
- `IMG_0001.cr3`
- `IMG_0001.dng`

这会被视为同一组。删除 JPG 时会同时删除该组 RAW。

## 当前交互模型

当前版本已经收敛为极简流程，不再包含“保留 / 跳过”等状态。

主界面只做三类事：

- 浏览照片
- 标记删除
- 恢复误标

真正删除动作被放进“查看已标记删除”子界面中完成，避免主界面误删。

### 主界面

- 选择目录
- 浏览照片
- 左右滑动切图
- 标记删除
- 恢复
- 打开删除管理子界面

### 已标记删除子界面

- 查看所有已标记删除缩略图
- 单击多选
- 长按看大图
- 全选 / 取消全选
- 恢复已选择
- 删除已选择

## 性能设计

为了避免手机端“每切一张图就重新加载”的卡顿，当前版本已经实现：

- LRU 预览缓存
- 当前图优先加载
- 向后预读
- 向前少量保留
- 删除缩略图异步加载

当前参数：

- 预览缓存：`24`
- 向后预读：`8`
- 向前保留：`3`

## 项目结构

```text
photo-culler-android/
├─ app/                         # Android app 主工程
├─ build_tool/                  # Windows 桌面打包安装工具
├─ icon.png                     # 外部提供的图标原图
├─ icon_square_1024.png         # 处理后的方形图标母图
├─ README.md
├─ 需求设计文档.md
├─ build.gradle
├─ settings.gradle
├─ gradlew.bat
└─ local.properties
```

## 关键代码位置

- 主逻辑：[MainActivity.java](F:\photo-culler\photo-culler-android\app\src\main\java\com\photoculler\android\MainActivity.java)
- 主界面布局：[activity_main.xml](F:\photo-culler\photo-culler-android\app\src\main\res\layout\activity_main.xml)
- 删除管理弹窗：[dialog_deleted_items.xml](F:\photo-culler\photo-culler-android\app\src\main\res\layout\dialog_deleted_items.xml)
- 大图预览弹窗：[dialog_deleted_preview.xml](F:\photo-culler\photo-culler-android\app\src\main\res\layout\dialog_deleted_preview.xml)
- 启动图标资源：`app/src/main/res/mipmap-*dpi/ic_launcher.png`

## 构建环境

- JDK 17
- Android SDK
- Gradle 8.4（通过项目内 `gradlew.bat` 调用本机缓存）
- `compileSdk 34`
- `targetSdk 34`
- `minSdk 26`

说明：

- 当前工程已经能成功执行 `assembleDebug`
- 如果准备上架，后续应升级 `targetSdk` 并补齐 release signing / AAB / 隐私政策等发布工作

## 构建方式

在项目根目录执行：

```powershell
cmd /d /s /c "gradlew.bat assembleDebug"
```

输出 APK：

```text
app/build/outputs/apk/debug/app-debug.apk
```

## 安装辅助工具

项目内包含一个 Windows 桌面小工具，位于：

- [build_tool/android_build_tool.py](F:\photo-culler\photo-culler-android\build_tool\android_build_tool.py)
- [build_tool/启动打包安装工具.bat](F:\photo-culler\photo-culler-android\build_tool\启动打包安装工具.bat)

它可以帮助你：

- 构建 debug APK
- 检测 adb 设备
- 安装 APK 到手机
- 启动 App
- 卸载 App
- 打开 APK 输出目录

## 当前限制

- 删除是 Android 真实删除流程，不是桌面版回收站语义
- 暂不支持云同步
- 暂不支持账号系统
- 暂不支持完整图库管理
- 暂不支持多轮“保留 / 跳过”筛图流程

## 后续方向

优先建议：

- 已标记删除界面按目录分组
- 选中态视觉强化
- EXIF 方向处理完善
- 发布版打包、签名与上架准备

如果目标是商用，建议后续补齐：

- 隐私政策
- 发布签名
- Play Console 上架素材
- 真机稳定性测试
