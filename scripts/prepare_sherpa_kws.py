#!/usr/bin/env python3
import glob
import os
import shutil
import subprocess
import sys
import tarfile

AAR_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-static-link-onnxruntime-2.0.4.aar"
KWS_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01-mobile.tar.bz2"

AAR_OUT = "app/libs/sherpa-onnx.aar"
ASSETS_DIR = "app/src/main/assets/sherpa_kws"
TMP_DIR = "/tmp/sherpa_kws_build"


def download(url: str, dest: str):
    os.makedirs(os.path.dirname(dest), exist_ok=True)
    if os.path.isfile(dest) and os.path.getsize(dest) > 100_000:
        print(f"Cached: {dest} ({os.path.getsize(dest)/1024/1024:.2f} MB)")
        return
    print(f"Downloading {url} -> {dest}")
    subprocess.run(["curl", "-fL", "--retry", "3", url, "-o", dest], check=True)
    assert os.path.isfile(dest) and os.path.getsize(dest) > 100_000, f"Download failed: {dest}"
    print(f"Downloaded: {dest} ({os.path.getsize(dest)/1024/1024:.2f} MB)")


def main():
    os.makedirs("app/libs", exist_ok=True)
    os.makedirs(ASSETS_DIR, exist_ok=True)
    os.makedirs(TMP_DIR, exist_ok=True)

    download(AAR_URL, AAR_OUT)

    tar_path = os.path.join(TMP_DIR, "kws.tar.bz2")
    download(KWS_URL, tar_path)
    with tarfile.open(tar_path, "r:bz2") as tf:
        tf.extractall(TMP_DIR)

    src_dirs = [d for d in glob.glob(os.path.join(TMP_DIR, "sherpa-onnx-kws-*")) if os.path.isdir(d)]
    assert src_dirs, f"No extracted KWS dir in {TMP_DIR}"
    src = src_dirs[0]

    def pick_model(role: str) -> str:
        int8 = sorted(glob.glob(os.path.join(src, f"{role}*.int8.onnx")))
        if int8:
            return int8[0]
        plain = sorted(glob.glob(os.path.join(src, f"{role}*.onnx")))
        assert plain, f"Missing {role}*.onnx in {src}"
        return plain[0]

    for role in ("encoder", "decoder", "joiner"):
        chosen = pick_model(role)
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

    sp = None
    bpe_files = glob.glob(os.path.join(src, "*.model"))
    if bpe_files:
        try:
            subprocess.run([sys.executable, "-m", "pip", "install", "-q", "sentencepiece"], check=False)
            import sentencepiece as spm
            sp = spm.SentencePieceProcessor()
            sp.load(bpe_files[0])
            print(f"Using SentencePiece model: {os.path.basename(bpe_files[0])}")
        except Exception as e:
            print(f"SentencePiece unavailable ({e}); using greedy tokens.txt tokenizer")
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

    phrase_specs = [
        ("HEY MEERA", 1.80, 0.24, "Hey Meera"),
        ("HEY MIRA", 1.80, 0.24, "Hey Meera"),
        ("HEY MERA", 1.65, 0.26, "Hey Meera"),
        ("WAKE UP MEERA", 1.85, 0.22, "Wake up Meera"),
        ("WAKE UP MIRA", 1.85, 0.22, "Wake up Meera"),
        ("WAKE UP MERA", 1.70, 0.24, "Wake up Meera"),
        ("HELLO MEERA", 1.80, 0.24, "Hello Meera"),
        ("HELLO MIRA", 1.80, 0.24, "Hello Meera"),
        ("HELLO MERA", 1.65, 0.26, "Hello Meera"),
        ("OKAY MEERA", 1.75, 0.25, "Okay Meera"),
        ("OKAY MIRA", 1.75, 0.25, "Okay Meera"),
        ("OK MEERA", 1.70, 0.26, "OK Meera"),
        ("OK MIRA", 1.70, 0.26, "OK Meera"),
        ("HI MEERA", 1.55, 0.30, "Hi Meera"),
        ("HI MIRA", 1.55, 0.30, "Hi Meera"),
    ]

    kw_lines = []
    seen = set()
    for phrase, boost, thresh, label in phrase_specs:
        toks = tokenize_phrase(phrase)
        if not toks or not all(t in vocab for t in toks):
            print(f"SKIP invalid tokens for '{phrase}': {toks}")
            continue
        key = " ".join(toks)
        if key in seen:
            continue
        seen.add(key)
        kw_lines.append(f"{key} :{boost:.2f} #{thresh:.2f} @{label}")

    assert len(kw_lines) >= 6, f"Too few verified keywords: {len(kw_lines)}"
    kw_out = os.path.join(ASSETS_DIR, "keywords.txt")
    with open(kw_out, "w", encoding="utf-8") as f:
        f.write("\n".join(kw_lines) + "\n")

    print(f"Generated {len(kw_lines)} verified keywords in {kw_out}:")
    for ln in kw_lines:
        print("  ", ln)


if __name__ == "__main__":
    main()
