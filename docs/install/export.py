"""把 install-guide.html 导出成一整页的 PDF 和一张长图（用 Edge 无头模式，不用装别的库）。

用法：python docs/install/export.py
"""
import re
import subprocess
import tempfile
from pathlib import Path

EDGE = r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe"
HERE = Path(__file__).resolve().parent
SOURCE = HERE / "install-guide.html"
PDF = HERE / "Kirie-手机端安装指导.pdf"
PNG = HERE / "Kirie-手机端安装指导.png"
WIDTH = 390  # 和 html 里 body 的宽度一致
SCALE = 3    # 长图宽 1170 像素，手机上看是清楚的


def edge(profile, *args):
    """用单独的用户目录启动，不受正在开着的 Edge 影响。"""
    result = subprocess.run(
        [EDGE, "--headless", "--disable-gpu", f"--user-data-dir={profile}",
         "--hide-scrollbars", "--virtual-time-budget=5000", *args, SOURCE.as_uri()],
        capture_output=True, timeout=120, check=True)
    return result.stdout.decode("utf-8", "replace")


def main():
    for old in (PDF, PNG):
        old.unlink(missing_ok=True)
    with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as profile:
        dom = edge(profile, f"--window-size={WIDTH},1000", "--dump-dom")
        found = re.search(r'data-height="(\d+)"', dom)
        if not found:
            raise SystemExit("没量到页面高度，检查 install-guide.html 末尾的脚本")
        height = int(found.group(1))
        edge(profile, "--no-pdf-header-footer", f"--print-to-pdf={PDF}")
        edge(profile, f"--window-size={WIDTH},{height}",
             f"--force-device-scale-factor={SCALE}", f"--screenshot={PNG}")
    for out in (PDF, PNG):
        if not out.exists():
            raise SystemExit(f"没有生成 {out.name}")
        print(f"{out.name}  {out.stat().st_size / 1024:.0f} KB")
    print(f"页面 {WIDTH} x {height}")


if __name__ == "__main__":
    main()
