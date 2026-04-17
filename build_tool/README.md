# build_tool

这个目录提供一个基于 `tkinter` 的 Windows 桌面小工具，用来对 `photo-culler-android` 工程执行常见操作：

- 构建 `debug` APK
- 检测 ADB 设备
- 安装 APK 到已连接手机
- 启动手机上的应用
- 卸载应用
- 打开 APK 输出目录

## 启动方式

直接双击：

```text
启动打包安装工具.bat
```

或命令行运行：

```powershell
python android_build_tool.py
```

## 依赖

- Windows
- Python
- Android SDK / `adb`
- 工程根目录存在 `gradlew.bat`

## 默认约定

- APK 路径：`app/build/outputs/apk/debug/app-debug.apk`
- 包名：`com.photoculler.android`

如果后续包名或构建变体变化，需要同步修改 `android_build_tool.py` 中的常量。
