"""Fetch the exact Yomihon v0.4.3 panel detector for a local Android build."""
import hashlib
from pathlib import Path
import subprocess
import tempfile

URL = (
    "https://huggingface.co/leoxs22/manga-panel-detector-yolo26n/resolve/main/"
    "manga_panel_detector_int8.tflite"
)
SHA256 = "b1a7d8d4492e04a777ae0d3efd9dc1fbd6e8f361971eadb813279ce3dfd1b464"
TARGET = Path(__file__).resolve().parents[1] / "data/src/main/assets/panel_detector/model.tflite"


def main():
    TARGET.parent.mkdir(parents=True, exist_ok=True)
    if TARGET.exists():
        if hashlib.sha256(TARGET.read_bytes()).hexdigest() != SHA256:
            raise SystemExit(f"Unexpected model at {TARGET}. Move it aside before downloading.")
        print("Panel model already present. SHA-256 verified.")
        return

    with tempfile.TemporaryDirectory(dir=TARGET.parent) as directory:
        path = Path(directory) / TARGET.name
        subprocess.run([
            "curl", "--fail", "--location", "--proto", "=https", "--retry", "3",
            "--max-time", "120", "--output", str(path), URL,
        ], check=True)
        if hashlib.sha256(path.read_bytes()).hexdigest() != SHA256:
            raise SystemExit("SHA-256 mismatch. Refusing to package the downloaded file.")
        path.replace(TARGET)
    print("Panel model downloaded. SHA-256 verified.")


if __name__ == "__main__":
    main()
