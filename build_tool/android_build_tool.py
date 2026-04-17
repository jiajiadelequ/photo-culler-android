import os
import queue
import subprocess
import threading
import tkinter as tk
from pathlib import Path
from tkinter import messagebox, ttk


PROJECT_ROOT = Path(__file__).resolve().parents[1]
BUILD_DIR = PROJECT_ROOT / "app" / "build" / "outputs" / "apk" / "debug"
APK_PATH = BUILD_DIR / "app-debug.apk"
GRADLEW = PROJECT_ROOT / "gradlew.bat"
PACKAGE_NAME = "com.photoculler.android"


def find_adb() -> str | None:
    adb_from_path = shutil_which("adb")
    if adb_from_path:
        return adb_from_path

    sdk_root = os.environ.get("ANDROID_SDK_ROOT") or os.environ.get("ANDROID_HOME")
    if sdk_root:
        candidate = Path(sdk_root) / "platform-tools" / "adb.exe"
        if candidate.exists():
            return str(candidate)
    return None


def shutil_which(command: str) -> str | None:
    path_value = os.environ.get("PATH", "")
    for folder in path_value.split(os.pathsep):
        folder = folder.strip('"')
        if not folder:
            continue
        candidate = Path(folder) / f"{command}.exe"
        if candidate.exists():
            return str(candidate)
    return None


class BuildToolApp:
    def __init__(self, root: tk.Tk) -> None:
        self.root = root
        self.root.title("Photo Culler Android 打包安装工具")
        self.root.geometry("860x620")
        self.root.minsize(760, 540)

        self.log_queue: queue.Queue[tuple[str, str]] = queue.Queue()
        self.is_busy = False
        self.adb_path = find_adb()

        self._build_ui()
        self._refresh_status()
        self.root.after(100, self._drain_log_queue)

    def _build_ui(self) -> None:
        outer = ttk.Frame(self.root, padding=12)
        outer.pack(fill="both", expand=True)
        outer.columnconfigure(0, weight=1)
        outer.rowconfigure(2, weight=1)

        title = ttk.Label(
            outer,
            text="Android 打包与安装工具",
            font=("Microsoft YaHei UI", 13, "bold"),
        )
        title.grid(row=0, column=0, sticky="w")

        top = ttk.Frame(outer, padding=(0, 10, 0, 10))
        top.grid(row=1, column=0, sticky="ew")
        top.columnconfigure(1, weight=1)

        ttk.Label(top, text="工程目录").grid(row=0, column=0, sticky="w", padx=(0, 8))
        self.project_var = tk.StringVar(value=str(PROJECT_ROOT))
        ttk.Entry(top, textvariable=self.project_var, state="readonly").grid(row=0, column=1, sticky="ew")

        ttk.Label(top, text="ADB").grid(row=1, column=0, sticky="w", padx=(0, 8), pady=(8, 0))
        self.adb_var = tk.StringVar(value=self.adb_path or "未找到 adb")
        ttk.Entry(top, textvariable=self.adb_var, state="readonly").grid(row=1, column=1, sticky="ew", pady=(8, 0))

        ttk.Label(top, text="APK").grid(row=2, column=0, sticky="w", padx=(0, 8), pady=(8, 0))
        self.apk_var = tk.StringVar(value=str(APK_PATH))
        ttk.Entry(top, textvariable=self.apk_var, state="readonly").grid(row=2, column=1, sticky="ew", pady=(8, 0))

        actions = ttk.Frame(outer)
        actions.grid(row=2, column=0, sticky="nsew")
        actions.columnconfigure(0, weight=1)
        actions.rowconfigure(1, weight=1)

        button_bar_1 = ttk.Frame(actions)
        button_bar_1.grid(row=0, column=0, sticky="ew")

        self.build_button = ttk.Button(button_bar_1, text="构建 Debug APK", command=self.build_apk)
        self.build_button.grid(row=0, column=0, padx=(0, 8))

        self.refresh_button = ttk.Button(button_bar_1, text="刷新状态", command=self._refresh_status)
        self.refresh_button.grid(row=0, column=1, padx=(0, 8))

        self.devices_button = ttk.Button(button_bar_1, text="检测设备", command=self.check_devices)
        self.devices_button.grid(row=0, column=2, padx=(0, 8))

        self.install_button = ttk.Button(button_bar_1, text="安装到手机", command=self.install_apk)
        self.install_button.grid(row=0, column=3, padx=(0, 8))

        self.open_apk_button = ttk.Button(button_bar_1, text="打开 APK 目录", command=self.open_apk_dir)
        self.open_apk_button.grid(row=0, column=4)

        button_bar_2 = ttk.Frame(actions, padding=(0, 8, 0, 8))
        button_bar_2.grid(row=1, column=0, sticky="ew")

        self.launch_button = ttk.Button(button_bar_2, text="启动 App", command=self.launch_app)
        self.launch_button.grid(row=0, column=0, padx=(0, 8))

        self.uninstall_button = ttk.Button(button_bar_2, text="卸载 App", command=self.uninstall_app)
        self.uninstall_button.grid(row=0, column=1, padx=(0, 8))

        self.clear_log_button = ttk.Button(button_bar_2, text="清空日志", command=self.clear_log)
        self.clear_log_button.grid(row=0, column=2)

        status_frame = ttk.LabelFrame(actions, text="状态", padding=10)
        status_frame.grid(row=2, column=0, sticky="ew")
        status_frame.columnconfigure(1, weight=1)

        ttk.Label(status_frame, text="Gradle").grid(row=0, column=0, sticky="w", padx=(0, 8))
        self.gradle_status_var = tk.StringVar(value="检测中")
        ttk.Label(status_frame, textvariable=self.gradle_status_var).grid(row=0, column=1, sticky="w")

        ttk.Label(status_frame, text="ADB").grid(row=1, column=0, sticky="w", padx=(0, 8), pady=(6, 0))
        self.adb_status_var = tk.StringVar(value="检测中")
        ttk.Label(status_frame, textvariable=self.adb_status_var).grid(row=1, column=1, sticky="w", pady=(6, 0))

        ttk.Label(status_frame, text="APK").grid(row=2, column=0, sticky="w", padx=(0, 8), pady=(6, 0))
        self.apk_status_var = tk.StringVar(value="检测中")
        ttk.Label(status_frame, textvariable=self.apk_status_var).grid(row=2, column=1, sticky="w", pady=(6, 0))

        log_frame = ttk.LabelFrame(outer, text="日志", padding=10)
        log_frame.grid(row=3, column=0, sticky="nsew", pady=(10, 0))
        log_frame.columnconfigure(0, weight=1)
        log_frame.rowconfigure(0, weight=1)

        self.log_text = tk.Text(log_frame, wrap="word", height=20)
        self.log_text.grid(row=0, column=0, sticky="nsew")
        self.log_text.configure(state="disabled")

        scroll = ttk.Scrollbar(log_frame, orient="vertical", command=self.log_text.yview)
        scroll.grid(row=0, column=1, sticky="ns")
        self.log_text.configure(yscrollcommand=scroll.set)

    def _refresh_status(self) -> None:
        self.adb_path = find_adb()
        self.adb_var.set(self.adb_path or "未找到 adb")
        self.gradle_status_var.set("已找到 gradlew.bat" if GRADLEW.exists() else "未找到 gradlew.bat")
        self.adb_status_var.set(f"已找到: {self.adb_path}" if self.adb_path else "未找到 adb.exe")
        self.apk_status_var.set("已存在，可直接安装" if APK_PATH.exists() else "尚未构建")
        self._update_buttons()

    def _update_buttons(self) -> None:
        state = "disabled" if self.is_busy else "normal"
        self.build_button.configure(state=state if GRADLEW.exists() else "disabled")
        self.refresh_button.configure(state=state)
        self.devices_button.configure(state=state if self.adb_path else "disabled")
        self.install_button.configure(state=state if self.adb_path and APK_PATH.exists() else "disabled")
        self.open_apk_button.configure(state=state)
        self.launch_button.configure(state=state if self.adb_path else "disabled")
        self.uninstall_button.configure(state=state if self.adb_path else "disabled")
        self.clear_log_button.configure(state=state)

    def _append_log(self, text: str, tag: str = "info") -> None:
        self.log_text.configure(state="normal")
        self.log_text.insert("end", text + "\n")
        self.log_text.see("end")
        self.log_text.configure(state="disabled")

    def _drain_log_queue(self) -> None:
        while True:
            try:
                kind, payload = self.log_queue.get_nowait()
            except queue.Empty:
                break

            if kind == "log":
                self._append_log(payload)
            elif kind == "done":
                self.is_busy = False
                self._refresh_status()
            elif kind == "error":
                self._append_log(payload)
                self.is_busy = False
                self._refresh_status()
                messagebox.showerror("执行失败", payload)

        self.root.after(100, self._drain_log_queue)

    def _run_background(self, title: str, target) -> None:
        if self.is_busy:
            return
        self.is_busy = True
        self._update_buttons()
        self._append_log(f"== {title} ==")

        thread = threading.Thread(target=target, daemon=True)
        thread.start()

    def _run_process(self, args: list[str], cwd: Path | None = None) -> tuple[int, str]:
        process = subprocess.Popen(
            args,
            cwd=str(cwd) if cwd else None,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
            encoding="utf-8",
            errors="replace",
        )
        output_lines: list[str] = []
        assert process.stdout is not None
        for line in process.stdout:
            line = line.rstrip()
            output_lines.append(line)
            self.log_queue.put(("log", line))
        return_code = process.wait()
        return return_code, "\n".join(output_lines)

    def build_apk(self) -> None:
        def worker() -> None:
            code, _output = self._run_process([str(GRADLEW), "assembleDebug"], cwd=PROJECT_ROOT)
            if code != 0:
                self.log_queue.put(("error", "Gradle 构建失败，请查看日志。"))
                return
            self.log_queue.put(("log", f"构建完成: {APK_PATH}"))
            self.log_queue.put(("done", ""))

        self._run_background("开始构建 Debug APK", worker)

    def check_devices(self) -> None:
        if not self.adb_path:
            messagebox.showwarning("缺少 ADB", "未找到 adb.exe。")
            return

        def worker() -> None:
            code, output = self._run_process([self.adb_path, "devices"])
            if code != 0:
                self.log_queue.put(("error", "ADB 设备检测失败，请查看日志。"))
                return
            device_count = self._count_online_devices(output)
            self.log_queue.put(("log", f"在线设备数量: {device_count}"))
            self.log_queue.put(("done", ""))

        self._run_background("检测 ADB 设备", worker)

    def install_apk(self) -> None:
        if not self.adb_path:
            messagebox.showwarning("缺少 ADB", "未找到 adb.exe。")
            return
        if not APK_PATH.exists():
            messagebox.showwarning("缺少 APK", "请先构建 APK。")
            return

        def worker() -> None:
            device_code, device_output = self._run_process([self.adb_path, "devices"])
            if device_code != 0 or self._count_online_devices(device_output) == 0:
                self.log_queue.put(("error", "没有检测到可安装的在线设备。请先连接手机并开启 USB 调试。"))
                return

            code, _output = self._run_process([self.adb_path, "install", "-r", str(APK_PATH)])
            if code != 0:
                self.log_queue.put(("error", "APK 安装失败，请查看日志。"))
                return
            self.log_queue.put(("log", "安装成功。"))
            self.log_queue.put(("done", ""))

        self._run_background("安装 APK 到手机", worker)

    def launch_app(self) -> None:
        if not self.adb_path:
            messagebox.showwarning("缺少 ADB", "未找到 adb.exe。")
            return

        def worker() -> None:
            component = f"{PACKAGE_NAME}/.MainActivity"
            code, _output = self._run_process([self.adb_path, "shell", "am", "start", "-n", component])
            if code != 0:
                self.log_queue.put(("error", "启动 App 失败，请确认应用已经安装。"))
                return
            self.log_queue.put(("done", ""))

        self._run_background("启动手机上的 App", worker)

    def uninstall_app(self) -> None:
        if not self.adb_path:
            messagebox.showwarning("缺少 ADB", "未找到 adb.exe。")
            return

        confirmed = messagebox.askyesno("确认卸载", f"确认从手机卸载 {PACKAGE_NAME} 吗？")
        if not confirmed:
            return

        def worker() -> None:
            code, _output = self._run_process([self.adb_path, "uninstall", PACKAGE_NAME])
            if code != 0:
                self.log_queue.put(("error", "卸载失败，请查看日志。"))
                return
            self.log_queue.put(("log", "卸载完成。"))
            self.log_queue.put(("done", ""))

        self._run_background("从手机卸载 App", worker)

    def open_apk_dir(self) -> None:
        BUILD_DIR.mkdir(parents=True, exist_ok=True)
        os.startfile(str(BUILD_DIR))

    def clear_log(self) -> None:
        self.log_text.configure(state="normal")
        self.log_text.delete("1.0", "end")
        self.log_text.configure(state="disabled")

    @staticmethod
    def _count_online_devices(adb_devices_output: str) -> int:
        count = 0
        for line in adb_devices_output.splitlines():
            line = line.strip()
            if not line or line.startswith("List of devices attached"):
                continue
            if "\tdevice" in line:
                count += 1
        return count


def main() -> None:
    root = tk.Tk()
    style = ttk.Style(root)
    if "vista" in style.theme_names():
        style.theme_use("vista")
    app = BuildToolApp(root)
    app._append_log("工具已启动。")
    app._append_log(f"工程目录: {PROJECT_ROOT}")
    root.mainloop()


if __name__ == "__main__":
    main()
