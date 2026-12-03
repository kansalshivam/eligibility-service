"""Turn the Mozambique licence templates' eligibility lines into eligibility rule sets.

Usage:  python -I tools/templates_to_rulesets.py <templates_dir> <out_dir> <report.md>

For each template (folder with data/certificate-type.json and data/form-schema.json):
- each eligibilityCriteria line ("English / Portuguese") becomes one rule;
- every rule starts as kind PERSON (an officer checks it), because nothing here proves a line can be checked
  automatically; that is a human decision per line;
- the report lists, per line, form fields whose names share words with the line: candidates for turning the
  line into an ANSWER or RECORD rule after review.
Templates with a hand-written rule set (HAND_WRITTEN) are skipped.
No value, threshold or period is invented: rules carry only the template's own words.
"""
import json
import os
import re
import sys

HAND_WRITTEN = {"ANIMAL_MOVEMENT"}


def _yes(field):
    return {"field": field, "op": "equals", "value": "YES"}


def _t(key, en, pt):
    return {"key": key, "text": {"en": en, "pt": pt}}


VERIFIER_ROLES = [f"{r}.{s}" for r in ("internalverifier", "externalverifier")
                  for s in ("agriculture", "construction", "hospitality", "ict", "industry")]

# Reviewed upgrades: a line becomes an automatic check only where the licence's own form asks exactly what the line
# says (a YES/NO question). "full": the answer rule replaces the officer check. "partial": the officer check stays
# for what the form does not ask, and an answer rule is added for what it does. Answers are the applicant's own
# declaration; an officer can still verify them at inspection.
OVERRIDES = {
    "FERT_OPERATOR": {1: ("full", [{
        "check": {"all": [_yes("coveredVentilatedStorage"), _yes("storedApartFromFoodFeedSeed")]},
        "failReason": _t("ELIG_FERT_OPERATOR_R1_FAIL",
                         "Fertiliser premises must be covered, ventilated and kept apart from food, feed and seed.",
                         "As instalações de fertilizantes devem ser cobertas, ventiladas e separadas de alimentos, rações e sementes."),
        "nextStep": _t("ELIG_FERT_OPERATOR_R1_NEXT",
                       "Arrange storage that meets these conditions before applying.",
                       "Prepare um armazém que cumpra estas condições antes de pedir."),
    }])},
    "AQUACULTURE": {3: ("full", [{
        "check": {"all": [_yes("escapePrevention"), _yes("effluentManagement")]},
        "failReason": _t("ELIG_AQUACULTURE_R3_FAIL",
                         "The installation must prevent escapes and manage its effluent.",
                         "A instalação deve evitar fugas e gerir os seus efluentes."),
        "nextStep": _t("ELIG_AQUACULTURE_R3_NEXT",
                       "Put escape prevention and effluent management in place before applying.",
                       "Implemente a prevenção de fugas e a gestão de efluentes antes de pedir."),
    }])},
    "CASHEW": {
        1: ("full", [{"check": _yes("raisedDryStorage"),
                      "failReason": _t("ELIG_CASHEW_R1_FAIL", "A dry, raised warehouse for cashew is required.",
                                       "É necessário um armazém seco e elevado para o caju."),
                      "nextStep": _t("ELIG_CASHEW_R1_NEXT", "Arrange a dry, raised warehouse before applying.",
                                     "Prepare um armazém seco e elevado antes de pedir.")}]),
        2: ("full", [{"check": _yes("calibratedScales"),
                      "failReason": _t("ELIG_CASHEW_R2_FAIL", "Scales used for buying must be calibrated.",
                                       "As balanças usadas na compra devem estar calibradas."),
                      "nextStep": _t("ELIG_CASHEW_R2_NEXT", "Have the scales calibrated before applying.",
                                     "Calibre as balanças antes de pedir.")}]),
        3: ("full", [{"check": _yes("traceabilityRecordsKept"),
                      "failReason": _t("ELIG_CASHEW_R3_FAIL",
                                       "Records of quantities bought, processed and sold must be kept.",
                                       "Devem ser mantidos registos das quantidades compradas, processadas e vendidas."),
                      "nextStep": _t("ELIG_CASHEW_R3_NEXT", "Start keeping these records before applying.",
                                     "Comece a manter estes registos antes de pedir.")}]),
    },
    "PEST_DEALER": {
        1: ("partial", [{"id_suffix": "A",
                         "label": _t("ELIG_PEST_DEALER_R1A", "The store is locked and kept apart from food (from the form).",
                                     "O armazém está trancado e separado de alimentos (do formulário)."),
                         "check": {"all": [_yes("lockedStore"), _yes("storedApartFromFood")]},
                         "failReason": _t("ELIG_PEST_DEALER_R1A_FAIL",
                                          "Pesticides must be kept in a locked store, apart from food.",
                                          "Os pesticidas devem estar num armazém trancado, separado de alimentos."),
                         "nextStep": _t("ELIG_PEST_DEALER_R1A_NEXT", "Arrange a locked, separate store before applying.",
                                        "Prepare um armazém trancado e separado antes de pedir.")}]),
        2: ("partial", [{"id_suffix": "A",
                         "label": _t("ELIG_PEST_DEALER_R2A", "Safe handling training is completed (from the form).",
                                     "A formação em manuseamento seguro está concluída (do formulário)."),
                         "check": _yes("handlingTrainingCompleted"),
                         "failReason": _t("ELIG_PEST_DEALER_R2A_FAIL",
                                          "The person responsible must be trained in safe pesticide handling.",
                                          "O responsável deve ter formação em manuseamento seguro de pesticidas."),
                         "nextStep": _t("ELIG_PEST_DEALER_R2A_NEXT", "Complete the training before applying.",
                                        "Conclua a formação antes de pedir.")}]),
    },
    "VOCATIONAL_ASSESSOR": {3: ("full", [
        {"check": _yes("assessorTrainingCompleted"),
         "failReason": _t("ELIG_VOCATIONAL_ASSESSOR_R3_FAIL", "Assessor training must be completed.",
                          "A formação de avaliador deve estar concluída."),
         "nextStep": _t("ELIG_VOCATIONAL_ASSESSOR_R3_NEXT", "Complete assessor training before applying.",
                        "Conclua a formação de avaliador antes de pedir.")},
        {"id_suffix": "V",
         "label": _t("ELIG_VOCATIONAL_ASSESSOR_R3V", "Verifier training is completed, for verifier roles.",
                     "A formação de verificador está concluída, para funções de verificador."),
         "when": {"any": [{"field": "assessorCategory.selected", "op": "contains", "value": v} for v in VERIFIER_ROLES]},
         "check": _yes("verifierTrainingCompleted"),
         "failReason": _t("ELIG_VOCATIONAL_ASSESSOR_R3V_FAIL", "Verifier roles also need verifier training.",
                          "As funções de verificador também exigem formação de verificador."),
         "nextStep": _t("ELIG_VOCATIONAL_ASSESSOR_R3V_NEXT", "Complete verifier training, or apply for an assessor role only.",
                        "Conclua a formação de verificador, ou peça apenas a função de avaliador.")},
    ])},
}

STOP = set("""a an the of or and to for in on is are be by with from any all not no its it this that as at
o a os as de do da dos das e ou em um uma para por com que no na nos nas se ao""".split())


def _lic(code_needed, field, label_en, label_pt, fail_en, fail_pt, next_en, next_pt, suffix="A", only_if_given=False):
    """A RECORD rule asking LnP: is this licence number an approved, currently valid licence of type code_needed?"""
    r = {"id_suffix": suffix, "kind": "RECORD",
         "label": _t(f"ELIG_LIC_{code_needed}_{field}", label_en, label_pt),
         "record": {"schema": f"lnp:{code_needed}", "match": {"certificateNumber": f"$.{field}"},
                    "activeOn": "$today", "require": "EXISTS"},
         "failReason": _t(f"ELIG_LIC_{code_needed}_{field}_FAIL", fail_en, fail_pt),
         "nextStep": _t(f"ELIG_LIC_{code_needed}_{field}_NEXT", next_en, next_pt)}
    if only_if_given:
        r["when"] = {"field": field, "op": "isNotEmpty"}
    return r


_HEI = dict(code_needed="HEI_LICENCE", field="institutionLicenceNo",
            label_en="The institution holds a valid higher education institution licence (checked with the licence records).",
            label_pt="A instituição tem uma licença válida de instituição de ensino superior (verificado nos registos de licenças).",
            fail_en="The institution licence number was not found as an approved, valid higher education licence.",
            fail_pt="O número da licença da instituição não foi encontrado como licença de ensino superior aprovada e válida.",
            next_en="Check the licence number, or renew the institution licence first.",
            next_pt="Verifique o número da licença, ou renove primeiro a licença da instituição.", suffix="")

_EST = dict(code_needed="VET_ESTABLISHMENT",
            label_en="The establishment holds a valid veterinary establishment licence (checked with the licence records).",
            label_pt="O estabelecimento tem uma licença veterinária válida (verificado nos registos de licenças).",
            fail_en="The establishment licence number was not found as an approved, valid veterinary establishment licence.",
            fail_pt="O número da licença do estabelecimento não foi encontrado como licença veterinária aprovada e válida.",
            next_en="Check the establishment licence number.", next_pt="Verifique o número da licença do estabelecimento.",
            only_if_given=True)

OVERRIDES.update({
    "HE_PROGRAMME": {1: ("full", [_lic(**_HEI)])},
    "HEI_COOPERATION": {1: ("full", [_lic(**_HEI)])},
    "HEI_SUSPENSION": {1: ("full", [_lic(**_HEI)])},
    "FERT_PRODUCT": {2: ("partial", [_lic("FERT_OPERATOR", "registrantLicenceNumber",
        "The fertiliser operator licence of the registrant is valid (checked with the licence records).",
        "A licença de operador de fertilizantes do registante é válida (verificado nos registos de licenças).",
        "The fertiliser operator licence number was not found as an approved, valid licence.",
        "O número da licença de operador de fertilizantes não foi encontrado como licença aprovada e válida.",
        "Apply for or renew the fertiliser operator licence first.",
        "Peça ou renove primeiro a licença de operador de fertilizantes.")])},
    "FERT_TECH_LICENCE": {1: ("partial", [_lic("FERT_OPERATOR", "operatorLicenceNo",
        "The fertiliser operator licence of the applicant is valid (checked with the licence records).",
        "A licença de operador de fertilizantes do requerente é válida (verificado nos registos de licenças).",
        "The fertiliser operator licence number was not found as an approved, valid licence.",
        "O número da licença de operador de fertilizantes não foi encontrado como licença aprovada e válida.",
        "Apply for or renew the fertiliser operator licence first.",
        "Peça ou renove primeiro a licença de operador de fertilizantes.")])},
    "SEED_LOT_CERT": {
        1: ("partial", [_lic("SEED_OPERATOR", "producerLicenceNo",
            "The seed producer licence is valid (checked with the licence records).",
            "A licença de produtor de sementes é válida (verificado nos registos de licenças).",
            "The seed producer licence number was not found as an approved, valid licence.",
            "O número da licença de produtor de sementes não foi encontrado como licença aprovada e válida.",
            "Apply for or renew the seed producer licence first.",
            "Peça ou renove primeiro a licença de produtor de sementes.")]),
        2: ("partial", [_lic("SEED_VARIETY", "varietyRegistrationNo",
            "The variety is registered (checked with the variety registration records).",
            "A variedade está registada (verificado nos registos de variedades).",
            "The variety registration number was not found as an approved, valid registration.",
            "O número de registo da variedade não foi encontrado como registo aprovado e válido.",
            "Check the variety registration number.", "Verifique o número de registo da variedade.")]),
    },
    "ANIMAL_PRODUCT_MOVEMENT": {1: ("partial", [_lic(field="originEstablishmentLicenceNo", **_EST)])},
    "VET_IMPORT": {3: ("partial", [_lic(field="destinationEstablishmentLicenceNo", **_EST)])},
    "VET_EXPORT_CERT": {2: ("partial", [_lic(field="originEstablishmentLicenceNo", **_EST)])},
    "AQUACULTURE": {**OVERRIDES["AQUACULTURE"], 2: ("partial", [_lic("WATER_USE", "waterUseLicenceNo",
        "The water use licence given is valid (checked with the licence records).",
        "A licença de uso de água indicada é válida (verificado nos registos de licenças).",
        "The water use licence number was not found as an approved, valid licence.",
        "O número da licença de uso de água não foi encontrado como licença aprovada e válida.",
        "Check the water use licence number, or apply for one if it is required.",
        "Verifique o número da licença de uso de água, ou peça uma se for necessária.", only_if_given=True)])},
    "VOCATIONAL_QUALIFICATION": {1: ("partial", [_lic("TRAINING_PROVIDER", "providerAccreditationNo",
        "The accreditation of the training provider is valid (checked with the accreditation records).",
        "A acreditação do formador é válida (verificado nos registos de acreditação).",
        "The provider accreditation number was not found as an approved, valid accreditation.",
        "O número de acreditação do formador não foi encontrado como acreditação aprovada e válida.",
        "Check the accreditation number of the training provider.",
        "Verifique o número de acreditação do formador.")])},
})


def read_json(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def tracker_codes(templates_dir):
    """Folder name -> licence code, from 'Templates tracker.csv' next to the templates folder."""
    import csv
    path = os.path.join(os.path.dirname(templates_dir.rstrip("/\\")), "Templates tracker.csv")
    codes = {}
    if not os.path.exists(path):
        return codes
    with open(path, encoding="utf-8") as f:
        for row in csv.reader(f):
            if len(row) > 8 and row[1] and "(" in row[8]:
                m = re.search(r"\((\d\d_[a-z0-9_]+)\)", row[8])
                if m:
                    codes[m.group(1)] = row[1]
    return codes


def form_fields(schema):
    out = {}

    def walk(node, prefix):
        if not isinstance(node, dict):
            return
        for comb in ("allOf", "anyOf", "oneOf"):
            for part in node.get(comb) or []:
                if isinstance(part, dict):
                    walk(part, prefix)
                    walk(part.get("then"), prefix)
        for k, v in (node.get("properties") or {}).items():
            path = f"{prefix}.{k}" if prefix else k
            if isinstance(v, dict):
                out[path] = v.get("title") or ""
                walk(v, path)
                if isinstance(v.get("items"), dict):
                    walk(v["items"], path)

    walk(schema, "")
    return out


def words(text):
    parts = re.findall(r"[A-Za-zÀ-ÿ]+", text)
    split = []
    for p in parts:
        split += re.findall(r"[A-Z]?[a-zà-ÿ]+|[A-Z]+(?![a-z])", p) or [p]
    return {w.lower() for w in split if len(w) > 3 and w.lower() not in STOP}


def _names(name):
    en, pt = split_line(name)
    out = {"en": f"{en}: who can apply"}
    if pt:
        out["pt"] = f"{pt}: quem pode pedir"
    return out


def split_line(line):
    if " / " in line:
        en, pt = line.split(" / ", 1)
        return en.strip(), pt.strip()
    return line.strip(), None


def main(templates_dir, out_dir, report_path):
    os.makedirs(out_dir, exist_ok=True)
    codes = tracker_codes(templates_dir)
    report = ["# Mozambique templates: eligibility lines as rule sets", "",
              "Generated by `tools/templates_to_rulesets.py`. Every line starts as an officer check (PERSON).",
              "Candidate fields: form fields sharing words with the line; a person decides whether a line can be",
              "checked from them (ANSWER) or from a registry (RECORD). No values are invented.", ""]
    total_lines = 0
    made = 0
    stats = {"full": 0, "partial": 0, "officer": 0}
    for folder in sorted(os.listdir(templates_dir)):
        data = os.path.join(templates_dir, folder, "data")
        ct_path = os.path.join(data, "certificate-type.json")
        fs_path = os.path.join(data, "form-schema.json")
        if not os.path.exists(ct_path):
            continue
        code = codes.get(folder) or folder.split("_", 1)[1].upper()
        ct = read_json(ct_path)
        lines = ct.get("eligibilityCriteria") or []
        total_lines += len(lines)
        name = ct.get("name") or code
        report.append(f"## {folder} ({code}): {len(lines)} line(s)")
        if code in HAND_WRITTEN:
            report.append("Hand-written rule set (answers + registry checks). See rulesets/ANIMAL_MOVEMENT.json.")
            report.append("")
            continue
        fields = {}
        if os.path.exists(fs_path):
            fs = read_json(fs_path)
            fields = form_fields(fs.get("schema", fs))
        rules = []
        overrides = OVERRIDES.get(code, {})
        for i, line in enumerate(lines, 1):
            en, pt = split_line(line)
            text = {"en": en}
            if pt:
                text["pt"] = pt
            label = {"key": f"ELIG_{code}_R{i}", "text": text}
            source = {"key": f"ELIG_{code}_SRC{i}",
                      "text": {"en": f"Licence type eligibility line {i}", "pt": f"Critério de elegibilidade {i}"}}
            person = {"id": f"R{i}", "kind": "PERSON", "label": label, "source": source}
            mode, extra = overrides.get(i, (None, []))
            if mode != "full":
                rules.append(person)
            for x in extra:
                rule = {"id": f"R{i}{x.get('id_suffix', '')}", "kind": x.get("kind", "ANSWER"),
                        "label": x.get("label", label), "source": source}
                for k in ("when", "check", "record", "failReason", "nextStep"):
                    if k in x:
                        rule[k] = x[k]
                rules.append(rule)
            status = {"full": "AUTOMATIC", "partial": "PARTLY automatic + officer"}.get(mode,
                                                                                                         "officer check")
            lw = words(en)
            cands = sorted(f for f, title in fields.items() if words(f + " " + title) & lw)
            report.append(f"- R{i} [{status}]: {en}")
            if mode is None:
                report.append(f"  - candidate fields: {', '.join(cands[:8]) if cands else 'none'}")
            stats[mode or "officer"] += 1
        report.append("")
        if not rules:
            continue
        rs = {
            "code": f"MZ_{code}_ELIGIBILITY",
            "version": 1,
            "tenantId": "*",
            "name": {"key": f"ELIG_MZ_{code}", "text": _names(name)},
            "appliesTo": {"product": "LNP", "serviceCode": code},
            "rules": rules,
        }
        with open(os.path.join(out_dir, f"{code}.json"), "w", encoding="utf-8") as f:
            json.dump(rs, f, ensure_ascii=False, indent=2)
        made += 1
    report.insert(6, f"Templates: {made} generated rule sets plus {len(HAND_WRITTEN)} hand-written; "
                     f"{total_lines} eligibility lines in all. In the generated sets: {stats['full']} lines checked "
                     f"automatically (from the form, or from licences LnP issued), {stats['partial']} partly, "
                     f"{stats['officer']} by an officer. "
                     f"ANIMAL_MOVEMENT (hand-written): 3 of 4 lines automatic (answers + registry), 1 officer.")
    report.insert(7, "")
    with open(report_path, "w", encoding="utf-8") as f:
        f.write("\n".join(report) + "\n")
    print(f"rule sets written: {made}; lines: {total_lines}; {stats}; report: {report_path}")


if __name__ == "__main__":
    main(*sys.argv[1:4])
