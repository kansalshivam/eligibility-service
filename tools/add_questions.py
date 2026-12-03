"""Add `questions` to rule sets from each template's own form: question text from data/form-ui-config.json
(Control label + scope), type and options from data/form-schema.json, option labels from data/labels.json, and
category options from data/categories.json for "<field>.selected". Only fields the rules use. Nothing invented:
a field with no label in the form gets its field name.

Usage: python -I tools/add_questions.py <templates_dir> <rulesets_dir...>
"""
import glob
import json
import os
import sys


def load(p):
    with open(p, encoding="utf-8") as f:
        return json.load(f)


def text(s):
    if s is None:
        return None
    if " / " in s:
        en, pt = s.split(" / ", 1)
        return {"en": en.strip(), "pt": pt.strip()}
    return {"en": s.strip()}


def ui_labels(node, out):
    if isinstance(node, dict):
        if node.get("type") == "Control" and node.get("scope") and node.get("label"):
            path = node["scope"].replace("#/properties/", "").replace("/properties/", ".")
            path = path.replace("/items", "")
            out.setdefault(path, node["label"])
        for v in node.values():
            ui_labels(v, out)
    elif isinstance(node, list):
        for v in node:
            ui_labels(v, out)


def schema_node(schema, path):
    node = schema
    for part in path.split("."):
        props = (node or {}).get("properties") or {}
        if part in props:
            node = props[part]
            continue
        found = None
        for comb in ("allOf", "anyOf", "oneOf"):
            for p in (node or {}).get(comb) or []:
                for branch in (p, p.get("then") or {}):
                    if part in (branch.get("properties") or {}):
                        found = branch["properties"][part]
        if found is None and isinstance((node or {}).get("items"), dict):
            found = (node["items"].get("properties") or {}).get(part)
        node = found
        if node is None:
            return None
    return node


def fields_of(rs):
    out = []

    def add(f):
        if f and f != "$today":
            f = f[2:] if f.startswith("$.") else f
            if f not in out:
                out.append(f)

    def walk(c):
        if not c:
            return
        add(c.get("field"))
        v = c.get("value")
        if isinstance(v, str) and v.startswith("$."):
            add(v)
        for k in ("all", "any"):
            for x in c.get(k) or []:
                walk(x)
        walk(c.get("not"))

    for r in rs["rules"]:
        walk(r.get("when"))
        walk(r.get("check"))
        rec = r.get("record")
        if rec:
            for v in (rec.get("match") or {}).values():
                add(v)
            if rec.get("activeOn") and rec["activeOn"] != "$today":
                add(rec["activeOn"])
    return out


def main(templates_dir, *ruleset_dirs):
    by_code = {}
    for folder in os.listdir(templates_dir):
        if "_" in folder and os.path.isdir(os.path.join(templates_dir, folder, "data")):
            by_code[folder.split("_", 1)[1].upper()] = os.path.join(templates_dir, folder, "data")
    n = 0
    for d in ruleset_dirs:
        for path in glob.glob(os.path.join(d, "*.json")):
            rs = load(path)
            data = by_code.get(rs["appliesTo"]["serviceCode"])
            fields = fields_of(rs)
            if not data or not fields:
                rs.pop("questions", None)
                with open(path, "w", encoding="utf-8") as f:
                    json.dump(rs, f, ensure_ascii=False, indent=2)
                continue
            fs = load(os.path.join(data, "form-schema.json"))
            schema = fs.get("schema", fs)
            labels = {}
            ui = os.path.join(data, "form-ui-config.json")
            if os.path.exists(ui):
                ui_labels(load(ui), labels)
            msgs = {}
            lp = os.path.join(data, "labels.json")
            if os.path.exists(lp):
                for m in load(lp).get("messages", []):
                    msgs.setdefault(m["code"], m["message"])
            cats = []
            cp = os.path.join(data, "categories.json")
            if os.path.exists(cp):
                cats = [c for c in load(cp).get("categories", []) if c.get("isActive", True)]
            qs = {}
            for f in fields:
                base = f[:-len(".selected")] if f.endswith(".selected") else f
                node = schema_node(schema, f) or {}
                q = {"label": {"key": f"ELIG_Q_{rs['appliesTo']['serviceCode']}_{f}",
                               "text": text(labels.get(f) or labels.get(base)) or {"en": f}},
                     "type": "multiselect" if f.endswith(".selected") else (node.get("format") or node.get("type") or "string")}
                opts = node.get("enum") or [o.get("const") for o in node.get("oneOf", []) if isinstance(o, dict) and "const" in o]
                if f.endswith(".selected") and cats:
                    leaves = [c for c in cats if not any(o["path"].startswith(c["path"] + ".") for o in cats)]
                    names = {c["path"]: text(c.get("metadata", {}).get("name") or c["path"]) for c in cats}

                    def full(path):
                        # "Slaughter - Cattle", so options with the same leaf name under different groups differ.
                        parts = path.split(".")
                        chain = [names.get(".".join(parts[:i + 1])) for i in range(len(parts))]
                        chain = [c for c in chain if c]
                        return {lang: " - ".join(c.get(lang) or c.get("en") for c in chain)
                                for lang in ("en", "pt") if any(lang in c for c in chain)}

                    q["options"] = [{"value": c["path"], "label": {"text": full(c["path"])}} for c in leaves]
                elif opts:
                    q["options"] = [{"value": o, "label": {"text": text(msgs.get(o) or o)}} for o in opts]
                qs[f] = q
            rs["questions"] = qs
            with open(path, "w", encoding="utf-8") as f:
                json.dump(rs, f, ensure_ascii=False, indent=2)
            n += 1
    print(f"questions added to {n} rule set(s)")


if __name__ == "__main__":
    main(*sys.argv[1:])
