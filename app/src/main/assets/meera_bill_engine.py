#!/usr/bin/env python3
# Meera AI — High-Accuracy Batch Bill Engine (Termux + Windows PC compatible)
# Supports up to 50 files per run (.pdf, .docx, .jpg/.jpeg/.png/.webp, .txt, .csv).
import base64
import json
import os
import re
import sys
import time
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET
import zipfile
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime

try:
    from pypdf import PdfReader
except ImportError:
    PdfReader = None

try:
    import openpyxl
    from openpyxl.styles import Alignment, Border, Font, PatternFill, Side
    from openpyxl.utils import get_column_letter
except ImportError:
    print("ERROR: openpyxl missing. Run: pip install pypdf openpyxl", flush=True)
    sys.exit(1)

MODELS = ["gemini-3.8-flash", "gemini-3.5-flash", "gemini-3.5-flash-lite"]
PAGES_PER_CHUNK = 4
MAX_FILES = 50


def call_gemini_json(api_key: str, parts: list, timeout_sec: int = 75) -> dict:
    payload = {
        "contents": [{"parts": parts}],
        "generationConfig": {
            "temperature": 0.05,
            "maxOutputTokens": 8192,
            "responseMimeType": "application/json",
        },
    }
    data = json.dumps(payload).encode("utf-8")
    last_err = ""
    for model in MODELS:
        url = f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent"
        req = urllib.request.Request(
            url,
            data=data,
            headers={"Content-Type": "application/json", "x-goog-api-key": api_key},
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=timeout_sec) as resp:
                raw = json.loads(resp.read().decode("utf-8"))
            cand_parts = raw.get("candidates", [{}])[0].get("content", {}).get("parts", [])
            txt = "".join(p.get("text", "") for p in cand_parts if not p.get("thought")).strip()
            if txt:
                txt = re.sub(r"^```(?:json)?\s*|\s*```$", "", txt, flags=re.I).strip()
                parsed = json.loads(txt)
                if isinstance(parsed, dict):
                    return parsed
        except urllib.error.HTTPError as e:
            err_body = e.read().decode("utf-8", errors="ignore")[:180]
            last_err = f"{model} HTTP {e.code}: {err_body}"
        except Exception as e:
            last_err = f"{model} err: {e}"
        time.sleep(0.8)
    raise RuntimeError(last_err or "All Gemini models failed")


def extract_pdf_pages(path: str):
    if PdfReader is None:
        return None
    try:
        reader = PdfReader(path)
        pages = []
        for idx, page in enumerate(reader.pages):
            txt = (page.extract_text() or "").strip()
            pages.append((idx + 1, txt))
        return pages
    except Exception:
        return None


def extract_docx_text(path: str) -> str:
    try:
        with zipfile.ZipFile(path, "r") as zf:
            if "word/document.xml" not in zf.namelist():
                return ""
            xml_bytes = zf.read("word/document.xml")
        root = ET.fromstring(xml_bytes)
        ns = {"w": "http://schemas.openxmlformats.org/wordprocessingml/2006/main"}
        lines = []
        for elem in root.iter():
            if elem.tag.split("}")[-1] == "p":
                texts = [t.text for t in elem.findall(".//w:t", ns) if t.text]
                line = "".join(texts).strip()
                if line:
                    lines.append(line)
        return "\n".join(lines)
    except Exception:
        return ""


def build_extraction_prompt(rule_name: str, custom_prompt: str, file_name: str, chunk_label: str) -> str:
    return (
        "You are Meera AI's high-precision Billing & Document Data Extractor.\n"
        f"Rule Name: {rule_name}\n"
        f"Source File: {file_name} ({chunk_label})\n"
        f"USER CUSTOM COLUMNS / INSTRUCTIONS:\n{custom_prompt}\n\n"
        "STRICT RULES:\n"
        "1. A single PDF may contain 1 to 20+ separate bills/invoices. Extract EVERY SINGLE bill as its own row.\n"
        "2. ZERO HALLUCINATION: NEVER invent fake/dummy data (no 'Party A', no 'Admin', no fake dates, no fake bill numbers). "
        "If this file/chunk has NO matching bill or data, return {\"columns\": [], \"rows\": []}.\n"
        "3. VERBATIM QUALITY / MATERIAL DESCRIPTION: Copy the exact Material Description / Quality string verbatim from the bill (e.g. '90101 - 101 - RFD FRONT LAFAR' or 'CE BLACK'). NEVER strip leading codes/numbers and NEVER expand abbreviations or guess full forms.\n"
        "4. Keep numeric values as clean numbers (no commas or currency symbols inside numeric fields) so Excel formulas work.\n"
        "5. Return STRICT JSON ONLY in this exact schema:\n"
        "{\n"
        "  \"columns\": [\"Bill No\", \"Bill Date\", \"Prepared By\", \"Party Name\", \"Quality\", \"Rolls\", \"Qty (M)\", \"Rate\", \"Grand Total\"],\n"
        "  \"rows\": [\n"
        "    {\"Bill No\": \"8260104115\", \"Bill Date\": \"04.12.2026\", \"Prepared By\": \"...\", \"Party Name\": \"H.R.FABRICS\", \"Quality\": \"COTTON FIN - ZIMA SLUB\", \"Rolls\": 10, \"Qty (M)\": 1245.50, \"Rate\": 225, \"Grand Total\": 280237.50}\n"
        "  ]\n"
        "}\n"
        "Match the user's requested columns exactly."
    )


def process_single_file(api_key: str, rule_name: str, custom_prompt: str, fpath: str):
    fname = os.path.basename(fpath)
    ext = os.path.splitext(fname)[1].lower()
    all_cols = []
    all_rows = []

    if not os.path.isfile(fpath):
        return [], [], "MISSING_FILE"

    if ext == ".pdf":
        pages = extract_pdf_pages(fpath)
        total_text_chars = sum(len(t) for _, t in pages) if pages else 0

        if pages and total_text_chars >= 60:
            for start in range(0, len(pages), PAGES_PER_CHUNK):
                batch = pages[start : start + PAGES_PER_CHUNK]
                chunk_label = f"Pages {batch[0][0]}-{batch[-1][0]} of {len(pages)}"
                text_blob = "\n\n".join(f"--- PAGE {pno} ---\n{txt}" for pno, txt in batch)
                prompt = build_extraction_prompt(rule_name, custom_prompt, fname, chunk_label)
                res = call_gemini_json(api_key, [{"text": prompt + "\n\n=== DOCUMENT TEXT ===\n" + text_blob}])
                cols = res.get("columns") or []
                rows = res.get("rows") or []
                if cols and not all_cols:
                    all_cols = cols
                for r in rows:
                    if isinstance(r, dict):
                        r["_source_file"] = fname
                        all_rows.append(r)
            status = f"PDF_TEXT ({len(pages)}p -> {len(all_rows)} rows)"
        else:
            size_mb = os.path.getsize(fpath) / (1024 * 1024)
            if size_mb > 10:
                return [], [], f"SKIPPED_TOO_LARGE ({size_mb:.1f}MB scanned PDF)"
            with open(fpath, "rb") as f:
                b64 = base64.b64encode(f.read()).decode("ascii")
            prompt = build_extraction_prompt(rule_name, custom_prompt, fname, "Scanned PDF")
            res = call_gemini_json(
                api_key,
                [{"text": prompt}, {"inline_data": {"mime_type": "application/pdf", "data": b64}}],
                timeout_sec=90,
            )
            all_cols = res.get("columns") or []
            for r in (res.get("rows") or []):
                if isinstance(r, dict):
                    r["_source_file"] = fname
                    all_rows.append(r)
            status = f"PDF_VISION ({len(all_rows)} rows)"

    elif ext in (".jpg", ".jpeg", ".png", ".webp"):
        mime = "image/png" if ext == ".png" else ("image/webp" if ext == ".webp" else "image/jpeg")
        with open(fpath, "rb") as f:
            b64 = base64.b64encode(f.read()).decode("ascii")
        prompt = build_extraction_prompt(rule_name, custom_prompt, fname, "Image")
        res = call_gemini_json(
            api_key,
            [{"text": prompt}, {"inline_data": {"mime_type": mime, "data": b64}}],
        )
        all_cols = res.get("columns") or []
        for r in (res.get("rows") or []):
            if isinstance(r, dict):
                r["_source_file"] = fname
                all_rows.append(r)
        status = f"IMAGE ({len(all_rows)} rows)"

    elif ext == ".docx":
        txt = extract_docx_text(fpath)
        if not txt:
            return [], [], "DOCX_EMPTY"
        prompt = build_extraction_prompt(rule_name, custom_prompt, fname, "Word Document")
        res = call_gemini_json(api_key, [{"text": prompt + "\n\n=== WORD TEXT ===\n" + txt[:24000]}])
        all_cols = res.get("columns") or []
        for r in (res.get("rows") or []):
            if isinstance(r, dict):
                r["_source_file"] = fname
                all_rows.append(r)
        status = f"DOCX ({len(all_rows)} rows)"

    elif ext in (".txt", ".csv"):
        with open(fpath, "r", encoding="utf-8", errors="ignore") as f:
            txt = f.read()[:24000]
        prompt = build_extraction_prompt(rule_name, custom_prompt, fname, "Text/CSV")
        res = call_gemini_json(api_key, [{"text": prompt + "\n\n=== TEXT ===\n" + txt}])
        all_cols = res.get("columns") or []
        for r in (res.get("rows") or []):
            if isinstance(r, dict):
                r["_source_file"] = fname
                all_rows.append(r)
        status = f"TEXT ({len(all_rows)} rows)"
    else:
        return [], [], f"UNSUPPORTED ({ext})"

    return all_cols, all_rows, status


def to_number(val):
    if isinstance(val, (int, float)):
        return val
    if isinstance(val, str):
        s = val.strip().replace(",", "").replace("₹", "").replace("Rs.", "").replace("Rs", "").strip()
        if re.fullmatch(r"-?\d+(\.\d+)?", s):
            return float(s) if "." in s else int(s)
    return val


def write_industrial_excel(out_path: str, columns: list, rows: list, audit_rows: list):
    wb = openpyxl.Workbook()
    ws = wb.active
    ws.title = "All_Bills"

    header_fill = PatternFill("solid", fgColor="1E3A5F")
    total_fill = PatternFill("solid", fgColor="E8F0FE")
    zebra_fill = PatternFill("solid", fgColor="F8FAFC")
    header_font = Font(bold=True, color="FFFFFF", size=11)
    bold_font = Font(bold=True, size=11)
    thin = Side(border_style="thin", color="CBD5E1")
    border = Border(left=thin, right=thin, top=thin, bottom=thin)

    final_cols = list(columns) + (["Source File"] if "Source File" not in columns else [])

    # Sort rows by Bill No / Invoice No ascending for clean sequential register
    bill_col = next((c for c in columns if any(k in c.lower() for k in ("bill no", "invoice"))), None)
    if bill_col and rows:
        def _bill_sort_key(r):
            s = str(r.get(bill_col, "")).strip()
            nums = re.findall(r"\d+", s)
            return (0, int(nums[-1]), s) if nums else (1, 0, s)
        rows = sorted(rows, key=_bill_sort_key)

    def _display_col(c_name: str) -> str:
        low = c_name.strip().lower()
        if low in ("weight", "weight (0.00)", "quantity", "quantity (m)", "qty", "weight / qty (m)"):
            return "Qty (M)"
        return c_name

    for c_idx, col in enumerate(final_cols, 1):
        cell = ws.cell(1, c_idx, _display_col(col))
        cell.fill = header_fill
        cell.font = header_font
        cell.alignment = Alignment(horizontal="center", vertical="center")
        cell.border = border
    ws.row_dimensions[1].height = 24
    ws.freeze_panes = "A2"

    numeric_col_indices = set()
    for r_idx, row in enumerate(rows, 2):
        for c_idx, col in enumerate(final_cols, 1):
            raw_v = row.get("_source_file", "") if col == "Source File" else row.get(col, "")
            low_col = col.lower()
            is_id_col = any(k in low_col for k in ("bill no", "invoice", "date", "challan", "lot", "lr", "phone"))
            val = str(raw_v) if is_id_col else to_number(raw_v)
            if isinstance(val, (int, float)) and not is_id_col:
                numeric_col_indices.add(c_idx)
            cell = ws.cell(r_idx, c_idx, val)
            cell.border = border
            if r_idx % 2 == 1:
                cell.fill = zebra_fill
            if isinstance(val, float):
                cell.number_format = "#,##0.00"
                cell.alignment = Alignment(horizontal="right")
            elif isinstance(val, int) and not is_id_col:
                cell.number_format = "#,##0"
                cell.alignment = Alignment(horizontal="right")

    if rows:
        tot_r = len(rows) + 2
        avg_r = len(rows) + 3
        ws.cell(tot_r, 1, "Total").font = bold_font
        ws.cell(avg_r, 1, "Average").font = bold_font
        for c_idx in range(1, len(final_cols) + 1):
            ws.cell(tot_r, c_idx).fill = total_fill
            ws.cell(tot_r, c_idx).border = border
            ws.cell(avg_r, c_idx).border = border
            if c_idx in numeric_col_indices and c_idx > 1:
                col_let = get_column_letter(c_idx)
                is_rate_col = "rate" in final_cols[c_idx - 1].lower()
                if not is_rate_col:
                    tc = ws.cell(tot_r, c_idx, f"=SUM({col_let}2:{col_let}{tot_r-1})")
                    tc.font = bold_font
                    tc.number_format = "#,##0.00"
                ac = ws.cell(avg_r, c_idx, f"=AVERAGE({col_let}2:{col_let}{tot_r-1})")
                ac.font = bold_font
                ac.number_format = "#,##0.00"

    for c_idx, col in enumerate(final_cols, 1):
        max_len = max([len(str(col))] + [len(str(ws.cell(r, c_idx).value or "")) for r in range(2, len(rows) + 2)])
        ws.column_dimensions[get_column_letter(c_idx)].width = min(max(max_len + 4, 12), 38)

    party_col = next((c for c in columns if "party" in c.lower() or "customer" in c.lower()), None)
    amt_col = next((c for c in columns if any(k in c.lower() for k in ("grand total", "total", "amount"))), None)
    rolls_col = next((c for c in columns if "roll" in c.lower() or "pcs" in c.lower()), None)
    wt_col = next((c for c in columns if any(k in c.lower() for k in ("weight", "qty", "meter"))), None)

    if party_col and rows:
        ps = wb.create_sheet("Party_Summary")
        p_headers = ["Party Name", "Bills Count", "Total Rolls", "Total Qty (M)", "Grand Total"]
        for ci, h in enumerate(p_headers, 1):
            c = ps.cell(1, ci, h)
            c.fill = header_fill
            c.font = header_font
            c.border = border
        agg = {}
        for r in rows:
            pname = str(r.get(party_col, "Unknown")).strip() or "Unknown"
            entry = agg.setdefault(pname, [0, 0.0, 0.0, 0.0])
            entry[0] += 1
            for idx_k, cname in ((1, rolls_col), (2, wt_col), (3, amt_col)):
                if cname:
                    v = to_number(r.get(cname, 0))
                    if isinstance(v, (int, float)):
                        entry[idx_k] += float(v)
        for ri, (pname, vals) in enumerate(sorted(agg.items()), 2):
            ps.cell(ri, 1, pname).border = border
            ps.cell(ri, 2, vals[0]).border = border
            for ci, v in enumerate(vals[1:], 3):
                c = ps.cell(ri, ci, round(v, 2))
                c.number_format = "#,##0.00"
                c.border = border
        tr = len(agg) + 2
        ps.cell(tr, 1, "Total").font = bold_font
        for ci in range(1, 6):
            ps.cell(tr, ci).fill = total_fill
            ps.cell(tr, ci).border = border
            if ci >= 2:
                cl = get_column_letter(ci)
                tc = ps.cell(tr, ci, f"=SUM({cl}2:{cl}{tr-1})")
                tc.font = bold_font
                if ci >= 3:
                    tc.number_format = "#,##0.00"
        for ci, w in enumerate((28, 13, 14, 18, 18), 1):
            ps.column_dimensions[get_column_letter(ci)].width = w

    au = wb.create_sheet("Audit_Log")
    for ci, h in enumerate(["#", "File Name", "Rows Extracted", "Status"], 1):
        c = au.cell(1, ci, h)
        c.fill = header_fill
        c.font = header_font
        c.border = border
    for ri, (fn, rcnt, st) in enumerate(audit_rows, 2):
        au.cell(ri, 1, ri - 1).border = border
        au.cell(ri, 2, fn).border = border
        au.cell(ri, 3, rcnt).border = border
        au.cell(ri, 4, st).border = border
    for ci, w in enumerate((6, 38, 16, 36), 1):
        au.column_dimensions[get_column_letter(ci)].width = w

    os.makedirs(os.path.dirname(out_path), exist_ok=True)
    wb.save(out_path)


def main():
    if len(sys.argv) < 2:
        print("Usage: python3 meera_bill_engine.py <job.json>", flush=True)
        sys.exit(2)

    job_path = sys.argv[1]
    with open(job_path, "r", encoding="utf-8") as f:
        job = json.load(f)

    api_key = (job.get("api_key") or "").strip()
    rule_name = job.get("rule_name") or "Meera_Billing"
    custom_prompt = job.get("custom_prompt") or "Extract Bill No, Bill Date, Prepared By, Party Name, Quality, Rolls, Weight, Rate, Grand Total."
    files = (job.get("files") or [])[:MAX_FILES]
    out_path = job.get("output_path") or f"/sdcard/Download/{rule_name}_{datetime.now().strftime('%d%m%Y_%H%M')}.xlsx"
    result_json_path = job.get("result_json_path") or (job_path + ".result.json")

    if not api_key:
        raise ValueError("Missing Gemini API Key in job JSON")
    if not files:
        raise ValueError("No files provided in job JSON")

    master_cols = []
    master_rows = []
    audit_rows = []

    def _worker(item):
        idx, fpath = item
        fname = os.path.basename(fpath)
        print(f"[{idx}/{len(files)}] Processing: {fname}", flush=True)
        try:
            cols, rows, st = process_single_file(api_key, rule_name, custom_prompt, fpath)
            return idx, fname, cols, rows, st
        except Exception as e:
            print(f"  -> ERROR on {fname}: {e}", flush=True)
            return idx, fname, [], [], f"ERROR: {str(e)[:80]}"

    workers = min(3, max(1, len(files)))
    with ThreadPoolExecutor(max_workers=workers) as ex:
        results = list(ex.map(_worker, list(enumerate(files, 1))))

    results.sort(key=lambda x: x[0])
    for _, fname, cols, rows, st in results:
        if cols and not master_cols:
            master_cols = cols
        elif cols:
            for c in cols:
                if c not in master_cols:
                    master_cols.append(c)
        master_rows.extend(rows)
        audit_rows.append((fname, len(rows), st))

    if not master_rows:
        res_obj = {
            "ok": False,
            "files_processed": len(files),
            "rows_extracted": 0,
            "output_path": "",
            "message": f"{len(files)} फ़ाइलों में से कोई भी वैध बिल डेटा नहीं मिला (नकली डेटा नहीं बनाया गया)।",
        }
    else:
        write_industrial_excel(out_path, master_cols, master_rows, audit_rows)
        res_obj = {
            "ok": True,
            "files_processed": len(files),
            "rows_extracted": len(master_rows),
            "output_path": out_path,
            "message": f"हो गया! {len(files)} फ़ाइलों से {len(master_rows)} असली बिल निकालकर {os.path.basename(out_path)} तैयार कर दिया है।",
        }

    with open(result_json_path, "w", encoding="utf-8") as rf:
        json.dump(res_obj, rf, ensure_ascii=False, indent=2)
    print("MEERA_ENGINE_DONE: " + json.dumps(res_obj, ensure_ascii=False), flush=True)


if __name__ == "__main__":
    main()
