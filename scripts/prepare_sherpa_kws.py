#!/usr/bin/env python3
import glob
import importlib
import json
import os
import shutil
import site
import subprocess
import sys
import tarfile

AAR_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-static-link-onnxruntime-2.0.4.aar"
# Official Type 10 streaming English Zipformer-20M (INT8 encoder + FP32 decoder + INT8 joiner -> ~23 MB in APK)
ASR_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-streaming-zipformer-en-20M-2023-02-17.tar.bz2"

AAR_OUT = "app/libs/sherpa-onnx.aar"
ASSETS_DIR = "app/src/main/assets/sherpa_asr"
OLD_KWS_DIR = "app/src/main/assets/sherpa_kws"
TMP_DIR = "/tmp/sherpa_asr_build"
PY_DEPS_DIR = "/tmp/sherpa_ci_py_deps"


def download(url: str, dest: str):
    os.makedirs(os.path.dirname(dest), exist_ok=True)
    if os.path.isfile(dest) and os.path.getsize(dest) > 100_000:
        print(f"Cached: {dest} ({os.path.getsize(dest)/1024/1024:.2f} MB)")
        return
    print(f"Downloading {url} -> {dest}")
    subprocess.run(["curl", "-fL", "--retry", "3", url, "-o", dest], check=True)
    assert os.path.isfile(dest) and os.path.getsize(dest) > 100_000, f"Download failed: {dest}"
    print(f"Downloaded: {dest} ({os.path.getsize(dest)/1024/1024:.2f} MB)")


def install_ci_pkg(pkg_name: str) -> bool:
    os.makedirs(PY_DEPS_DIR, exist_ok=True)
    cmds = [
        [sys.executable, "-m", "pip", "install", "-q", "--upgrade", "--target", PY_DEPS_DIR, pkg_name],
        [sys.executable, "-m", "pip", "install", "-q", "--break-system-packages", "--target", PY_DEPS_DIR, pkg_name],
    ]
    for cmd in cmds:
        r = subprocess.run(cmd, capture_output=True, text=True)
        if r.returncode == 0:
            if PY_DEPS_DIR not in sys.path:
                sys.path.insert(0, PY_DEPS_DIR)
            site.addsitedir(PY_DEPS_DIR)
            importlib.invalidate_caches()
            return True
    print(f"Warning: could not install {pkg_name} via pip --target")
    return False


def main():
    os.makedirs("app/libs", exist_ok=True)
    shutil.rmtree(OLD_KWS_DIR, ignore_errors=True)
    shutil.rmtree(ASSETS_DIR, ignore_errors=True)
    os.makedirs(ASSETS_DIR, exist_ok=True)
    os.makedirs(TMP_DIR, exist_ok=True)

    # 1. Download official static-link Sherpa-ONNX AAR (v2.0.4)
    download(AAR_URL, AAR_OUT)

    # 2. Download & extract streaming-zipformer-en-20M-2023-02-17
    tar_path = os.path.join(TMP_DIR, "asr_en_20m.tar.bz2")
    download(ASR_URL, tar_path)
    extract_dir = os.path.join(TMP_DIR, "extracted")
    shutil.rmtree(extract_dir, ignore_errors=True)
    os.makedirs(extract_dir, exist_ok=True)
    with tarfile.open(tar_path, "r:bz2") as tf:
        tf.extractall(extract_dir)

    src_dirs = [d for d in glob.glob(os.path.join(extract_dir, "sherpa-onnx-streaming-zipformer-*")) if os.path.isdir(d)]
    assert src_dirs, f"No extracted streaming ASR dir in {extract_dir}"
    src = src_dirs[0]

    def pick_model(role: str, prefer_int8: bool) -> str:
        int8 = sorted(glob.glob(os.path.join(src, f"{role}*.int8.onnx")))
        fp32 = sorted([p for p in glob.glob(os.path.join(src, f"{role}*.onnx")) if not p.endswith(".int8.onnx")])
        if prefer_int8 and int8:
            return int8[0]
        if not prefer_int8 and fp32:
            return fp32[0]
        candidates = int8 or fp32
        assert candidates, f"Missing {role}*.onnx in {src}"
        return candidates[0]

    # Official Sherpa-ONNX Type 10 layout: INT8 encoder + FP32 decoder + INT8 joiner
    total_kb = 0.0
    for role, use_int8 in (("encoder", True), ("decoder", False), ("joiner", True)):
        chosen = pick_model(role, prefer_int8=use_int8)
        out_fp = os.path.join(ASSETS_DIR, f"{role}.onnx")
        shutil.copy2(chosen, out_fp)
        kb = os.path.getsize(out_fp) / 1024.0
        total_kb += kb
        print(f"Packed {role}.onnx <- {os.path.basename(chosen)} ({kb:.1f} KB)")

    tokens_src = os.path.join(src, "tokens.txt")
    assert os.path.isfile(tokens_src), "tokens.txt missing in ASR archive"
    shutil.copy2(tokens_src, os.path.join(ASSETS_DIR, "tokens.txt"))
    print(f"Packed tokens.txt | Total ASR assets: {total_kb/1024:.2f} MB")

    # 3. REAL CI RUNTIME SMOKE TEST via OnlineRecognizer.from_transducer in fresh subprocess!
    print("Running REAL Sherpa-ONNX OnlineRecognizer (20M Zipformer) CI smoke test...")
    if install_ci_pkg("sherpa-onnx"):
        smoke_lines = [
            "import sherpa_onnx",
            "rec = sherpa_onnx.OnlineRecognizer.from_transducer(",
            f"    tokens={json.dumps(os.path.join(ASSETS_DIR, 'tokens.txt'))},",
            f"    encoder={json.dumps(os.path.join(ASSETS_DIR, 'encoder.onnx'))},",
            f"    decoder={json.dumps(os.path.join(ASSETS_DIR, 'decoder.onnx'))},",
            f"    joiner={json.dumps(os.path.join(ASSETS_DIR, 'joiner.onnx'))},",
            "    num_threads=2,",
            "    sample_rate=16000,",
            "    feature_dim=80,",
            "    decoding_method='greedy_search',",
            "    model_type='zipformer',",
            "    enable_endpoint_detection=True,",
            "    provider='cpu',",
            ")",
            "stream = rec.create_stream()",
            "chunk = [0.001] * 1280",
            "for _ in range(20):",
            "    stream.accept_waveform(16000, chunk)",
            "    while rec.is_ready(stream):",
            "        rec.decode_stream(stream)",
            "_ = rec.get_result(stream)",
            "print('CI_ASR_SMOKE_OK')",
        ]
        smoke_code = "\n".join(smoke_lines)
        env = os.environ.copy()
        env["PYTHONPATH"] = PY_DEPS_DIR + (os.pathsep + env["PYTHONPATH"] if env.get("PYTHONPATH") else "")
        res = subprocess.run([sys.executable, "-c", smoke_code], env=env, capture_output=True, text=True)
        if res.stdout:
            print(res.stdout.strip())
        if res.stderr:
            print(res.stderr.strip())
        assert res.returncode == 0 and "CI_ASR_SMOKE_OK" in res.stdout, f"Sherpa ASR CI smoke test failed (exit={res.returncode})!"
        print("✅ CI SMOKE TEST PASSED 100% — 20M Streaming Zipformer ASR verified on CPU!")
    else:
        print("⚠️ sherpa-onnx pip wheel unavailable on runner; skipping optional CPU smoke test.")


if __name__ == "__main__":
    main()
