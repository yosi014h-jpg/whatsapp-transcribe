"""
Checks that the app's simple tokenization (one token per non-space character)
matches the real tokenizer, and prints the model's inputs/outputs and sample results.
Run in CI: python tools/nikud_check.py phonikud.onnx tokenizer.json
"""
import json
import sys

import numpy as np
import onnxruntime as ort
from tokenizers import Tokenizer

model_path, tok_path = sys.argv[1], sys.argv[2]
raw = json.load(open(tok_path, encoding="utf-8"))
print("normalizer:", json.dumps(raw.get("normalizer"))[:400])
print("pre_tokenizer:", json.dumps(raw.get("pre_tokenizer"))[:400])
print("post_processor:", json.dumps(raw.get("post_processor"))[:400])
print("model type:", raw["model"]["type"], "vocab:", len(raw["model"]["vocab"]))

tok = Tokenizer.from_file(tok_path)
vocab = raw["model"]["vocab"]
CLS, SEP, UNK = vocab["[CLS]"], vocab["[SEP]"], vocab["[UNK]"]


def simple(text):
    ids, offs = [CLS], [(0, 0)]
    for i, c in enumerate(text):
        if c.isspace():
            continue
        ids.append(vocab.get(c, UNK))
        offs.append((i, i + 1))
    ids.append(SEP)
    offs.append((0, 0))
    return ids, offs


samples = [
    "שלום עולם! מה קורה?",
    "הילד הלך לבית הספר ב-8:30 בבוקר, עם 2 חברים.",
    "Hello עולם, זה test של ABC.",
    "בעזרת ה' נסיים את העבודה עד יום שלישי",
]
ok = True
for s in samples:
    e = tok.encode(s)
    ids, offs = simple(s)
    same = e.ids == ids and [tuple(o) for o in e.offsets] == offs
    ok &= same
    print("MATCH" if same else "DIFF", s)
    if not same:
        print("  hf    ", e.ids, e.offsets)
        print("  simple", ids, offs)
print("ALL MATCH" if ok else "SOME DIFFER")

sess = ort.InferenceSession(model_path)
print("inputs:", [(i.name, i.type, i.shape) for i in sess.get_inputs()])
print("outputs:", [(o.name, o.type, o.shape) for o in sess.get_outputs()])

names = [o.name for o in sess.get_outputs()]
for s in samples:
    ids, _ = simple(s)
    a = np.array([ids], dtype=np.int64)
    out = dict(zip(names, sess.run(names, {
        "input_ids": a,
        "attention_mask": np.ones_like(a),
        "token_type_ids": np.zeros_like(a),
    })))
    print(s, {k: v.shape for k, v in out.items()})

# reference result via the official package logic
sys.path.insert(0, ".")
try:
    import subprocess
    subprocess.run([sys.executable, "-m", "pip", "install", "-q", "phonikud-onnx"], check=True)
    from phonikud_onnx import Phonikud
    p = Phonikud(model_path)
    for s in samples:
        print("REF:", p.add_diacritics(s))
except Exception as ex:  # reference only
    print("reference failed:", ex)
