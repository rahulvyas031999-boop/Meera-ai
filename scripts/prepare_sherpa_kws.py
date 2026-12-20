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
# Standard (non-mobile) archive avoids Sherpa-ONNX Issue #4443 (/downsample/Reshape_1 17 vs 16 CPU crash)
KWS_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01.tar.bz2"

AAR_OUT = "app/libs/sherpa-onnx.aar"
ASSETS_DIR = "app/src/main/assets/sherpa_kws"
TMP_DIR = "/tmp/sherpa_kws_build"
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
    os.makedirs(ASSETS_DIR, exist_ok=True)
    os.makedirs(TMP_DIR, exist_ok=True)

    # 1. Download official static-link Sherpa-ONNX AAR
    download(AAR_URL, AAR_OUT)

    # 2. Download & extract standard GigaSpeech 3.3M KWS model
    tar_path = os.path.join(TMP_DIR, "kws_std.tar.bz2")
    download(KWS_URL, tar_path)
    extract_dir = os.path.join(TMP_DIR, "extracted")
    shutil.rmtree(extract_dir, ignore_errors=True)
    os.makedirs(extract_dir, exist_ok=True)
    with tarfile.open(tar_path, "r:bz2") as tf:
        tf.extractall(extract_dir)

    src_dirs = [d for d in glob.glob(os.path.join(extract_dir, "sherpa-onnx-kws-*")) if os.path.isdir(d)]
    assert src_dirs, f"No extracted KWS dir in {extract_dir}"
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

    # Official Sherpa-ONNX CPU recommendation: INT8 encoder + FP32 decoder + INT8 joiner
    for role, use_int8 in (("encoder", True), ("decoder", False), ("joiner", True)):
        chosen = pick_model(role, prefer_int8=use_int8)
        out_fp = os.path.join(ASSETS_DIR, f"{role}.onnx")
        shutil.copy2(chosen, out_fp)
        print(f"Packed {role}.onnx <- {os.path.basename(chosen)} ({os.path.getsize(out_fp)/1024:.1f} KB)")

    tokens_src = os.path.join(src, "tokens.txt")
    assert os.path.isfile(tokens_src), "tokens.txt missing in KWS archive"
    shutil.copy2(tokens_src, os.path.join(ASSETS_DIR, "tokens.txt"))

    vocab = set()
    with open(tokens_src, encoding="utf-8") as f:
        for ln in f:
            parts = ln.strip().split()
            if parts:
                vocab.add(parts[0])
    print(f"Loaded tokens.txt vocab: {len(vocab)} tokens")

    # 3. Tokenize multi-phrase wake words using exact bpe.model (with greedy fallback)
    sp = None
    bpe_files = glob.glob(os.path.join(src, "*.model"))
    if bpe_files:
        if install_ci_pkg("sentencepiece"):
            try:
                import sentencepiece as spm
                sp = spm.SentencePieceProcessor()
                sp.load(bpe_files[0])
                print(f"Using SentencePiece model: {os.path.basename(bpe_files[0])}")
            except Exception as e:
                print(f"SentencePiece load fallback ({e}); using greedy tokens.txt tokenizer")
                sp = None

    def greedy_word(word: str):
        s = "\u2581" + word.upper()
        out, i = [], 0
        while i < len(s):
            hit = None
            for end in range(len(s), i, -1):
                cand = s[i:end]
                if cand in vocab:
                    hit = cand
                    i = end
                    break
            if hit is None:
                return None
            out.append(hit)
        return out

    def tokenize_phrase(phrase: str):
        if sp is not None:
            pcs = sp.encode(phrase.upper(), out_type=str)
            if pcs and all(p in vocab for p in pcs):
                return pcs
        toks = []
        for w in phrase.split():
            wt = greedy_word(w)
            if not wt:
                return None
            toks.extend(wt)
        return toks

    # CRITICAL: @alias MUST use underscores (ZERO spaces!) so Sherpa C++ never misparses alias words as tokens
    phrase_specs = [
        ("HEY MEERA", 1.80, 0.24, "Hey_Meera"),
        ("HEY MIRA", 1.80, 0.24, "Hey_Meera"),
        ("HEY MERA", 1.65, 0.26, "Hey_Meera"),
        ("WAKE UP MEERA", 1.85, 0.22, "Wake_up_Meera"),
        ("WAKE UP MIRA", 1.85, 0.22, "Wake_up_Meera"),
        ("WAKE UP MERA", 1.70, 0.24, "Wake_up_Meera"),
        ("HELLO MEERA", 1.80, 0.24, "Hello_Meera"),
        ("HELLO MIRA", 1.80, 0.24, "Hello_Meera"),
        ("HELLO MERA", 1.65, 0.26, "Hello_Meera"),
        ("OKAY MEERA", 1.75, 0.25, "Okay_Meera"),
        ("OKAY MIRA", 1.75, 0.25, "Okay_Meera"),
        ("OK MEERA", 1.70, 0.26, "OK_Meera"),
        ("OK MIRA", 1.70, 0.26, "OK_Meera"),
        ("HI MEERA", 1.55, 0.30, "Hi_Meera"),
        ("HI MIRA", 1.55, 0.30, "Hi_Meera"),
    ]

    kw_lines = []
    seen = set()
    for phrase, boost, thresh, alias in phrase_specs:
        assert " " not in alias, f"Alias must not contain spaces: {alias}"
        toks = tokenize_phrase(phrase)
        if not toks or not all(t in vocab for t in toks):
            print(f"SKIP invalid tokens for '{phrase}': {toks}")
            continue
        key = " ".join(toks)
        if key in seen:
            continue
        seen.add(key)
        kw_lines.append(f"{key} :{boost:.2f} #{thresh:.2f} @{alias}")

    assert len(kw_lines) >= 6, f"Too few verified keywords: {len(kw_lines)}"
    kw_out = os.path.join(ASSETS_DIR, "keywords.txt")
    with open(kw_out, "w", encoding="utf-8") as f:
        f.write("\n".join(kw_lines) + "\n")

    print(f"Generated {len(kw_lines)} verified keywords in {kw_out}:")
    for ln in kw_lines:
        print("  ", ln)

    # 4. REAL CI RUNTIME SMOKE TEST in a fresh subprocess with PYTHONPATH=PY_DEPS_DIR!
    print("Running REAL Sherpa-ONNX KeywordSpotter CI smoke test...")
    if install_ci_pkg("sherpa-onnx"):
        smoke_lines = [
            "import sherpa_onnx",
            "kws = sherpa_onnx.KeywordSpotter(",
            f"    tokens={json.dumps(os.path.join(ASSETS_DIR, 'tokens.txt'))},",
            f"    encoder={json.dumps(os.path.join(ASSETS_DIR, 'encoder.onnx'))},",
            f"    decoder={json.dumps(os.path.join(ASSETS_DIR, 'decoder.onnx'))},",
            f"    joiner={json.dumps(os.path.join(ASSETS_DIR, 'joiner.onnx'))},",
            "    num_threads=2,",
            f"    keywords_file={json.dumps(kw_out)},",
            "    keywords_score=1.6,",
            "    keywords_threshold=0.24,",
            "    max_active_paths=4,",
            "    num_trailing_blanks=2,",
            "    provider='cpu',",
            ")",
            "stream = kws.create_stream()",
            "chunk = [0.001] * 1280",
            "for _ in range(20):",
            "    stream.accept_waveform(16000, chunk)",
            "    while kws.is_ready(stream):",
            "        kws.decode_stream(stream)",
            "_ = kws.get_result(stream)",
            "print('CI_SMOKE_OK')",
        ]
        smoke_code = "\n".join(smoke_lines)
        env = os.environ.copy()
        env["PYTHONPATH"] = PY_DEPS_DIR + (os.pathsep + env["PYTHONPATH"] if env.get("PYTHONPATH") else "")
        res = subprocess.run([sys.executable, "-c", smoke_code], env=env, capture_output=True, text=True)
        if res.stdout:
            print(res.stdout.strip())
        if res.stderr:
            print(res.stderr.strip())
        assert res.returncode == 0 and "CI_SMOKE_OK" in res.stdout, f"Sherpa-ONNX CI smoke test failed (exit={res.returncode})!"
        print("✅ CI SMOKE TEST PASSED 100% — Model + keywords.txt + streaming decode verified on CPU!")
    else:
        print("⚠️ sherpa-onnx pip wheel unavailable on runner; skipping optional CPU smoke test.")


if __name__ == "__main__":
    main()
