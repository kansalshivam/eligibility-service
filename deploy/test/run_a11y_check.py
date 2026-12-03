"""Accessibility and narrow-screen check of the block's own screens, on a running local service.

    python -I deploy/test/run_a11y_check.py [base]     (default base http://127.0.0.1:8099/eligibility)

Checks, for the rule screen and the officer panel (opened through the stand-in host):
- every form control has an accessible name; every button has text;
- text colour contrast at least 4.5:1 (3:1 for large text), computed from the page's own styles;
- keyboard: Tab reaches the main controls and focus is visible;
- at phone width (375 px) nothing runs off the side of the screen.
Writes deploy/test/a11y_results.json. Exit code 1 if any check fails.
"""
import json
import pathlib
import sys

from playwright.sync_api import sync_playwright

HERE = pathlib.Path(__file__).resolve().parent
BASE = sys.argv[1] if len(sys.argv) > 1 else "http://127.0.0.1:8099/eligibility"
results = []


def record(name, ok, detail=""):
    results.append({"check": name, "pass": bool(ok), "detail": str(detail)[:400]})
    print(("PASS " if ok else "FAIL ") + name + (f"  ({str(detail)[:300]})" if detail else ""), flush=True)


AUDIT_JS = r"""
() => {
  const lum = c => { const m = c.match(/[\d.]+/g).map(Number); const a = m.length > 3 ? m[3] : 1;
    const f = v => { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); };
    return { l: 0.2126 * f(m[0]) + 0.7152 * f(m[1]) + 0.0722 * f(m[2]), a }; };
  const bgOf = el => { for (let e = el; e; e = e.parentElement) { const c = getComputedStyle(e).backgroundColor;
      if (c && !c.endsWith(', 0)') && c !== 'transparent') return c; } return 'rgb(255, 255, 255)'; };
  const unnamed = [], noText = [], low = [];
  document.querySelectorAll('input, select, textarea').forEach(el => {
    if (el.type === 'hidden' || el.offsetParent === null) return;
    const named = el.getAttribute('aria-label') || (el.id && document.querySelector('label[for="' + el.id + '"]')) || el.closest('label');
    if (!named) unnamed.push(el.id || el.name || el.outerHTML.slice(0, 60));
  });
  document.querySelectorAll('button').forEach(b => { if (b.offsetParent !== null && !b.textContent.trim() && !b.getAttribute('aria-label')) noText.push(b.outerHTML.slice(0, 60)); });
  const seen = new Set();
  document.querySelectorAll('body *').forEach(el => {
    if (el.offsetParent === null || el.closest('select')) return;
    const own = [...el.childNodes].some(n => n.nodeType === 3 && n.textContent.trim());
    if (!own) return;
    const cs = getComputedStyle(el);
    if (el.disabled || el.closest('button:disabled')) return;
    const fg = lum(cs.color), bg = lum(bgOf(el));
    const ratio = (Math.max(fg.l, bg.l) + 0.05) / (Math.min(fg.l, bg.l) + 0.05);
    const size = parseFloat(cs.fontSize), bold = parseInt(cs.fontWeight) >= 700;
    const need = (size >= 24 || (size >= 18.66 && bold)) ? 3 : 4.5;
    if (ratio < need) { const key = cs.color + '|' + bgOf(el); if (!seen.has(key)) { seen.add(key);
      low.push(el.tagName.toLowerCase() + '.' + el.className + ' "' + el.textContent.trim().slice(0, 30) + '" ' + ratio.toFixed(2) + ':1 (' + cs.color + ' on ' + bgOf(el) + ')'); } }
  });
  return { unnamed, noText, low, overflow: document.documentElement.scrollWidth - document.documentElement.clientWidth };
}
"""


def audit(page_or_frame, label):
    r = page_or_frame.evaluate(AUDIT_JS)
    record(f"{label}: every control has a name", not r["unnamed"], r["unnamed"])
    record(f"{label}: every button has text", not r["noText"], r["noText"])
    record(f"{label}: text contrast", not r["low"], "; ".join(r["low"]))
    return r


def keyboard(page, label, expected_ids):
    reached, outline = [], set()
    for _ in range(40):
        page.keyboard.press("Tab")
        info = page.evaluate("() => { const e = document.activeElement; const s = getComputedStyle(e);"
                             " return [e.id || e.textContent.trim().slice(0, 20), s.outlineStyle + ' ' + s.outlineWidth]; }")
        reached.append(info[0])
        outline.add(info[1])
    missing = [i for i in expected_ids if i not in reached]
    record(f"{label}: Tab reaches the main controls", not missing, f"missing {missing}" if missing else "")
    record(f"{label}: focus is visible", any(o.split()[0] not in ("none", "") and o.split()[1] != "0px" for o in outline), outline)


with sync_playwright() as p:
    b = p.chromium.launch()

    # Rule screen, opened on its own.
    page = b.new_page(viewport={"width": 1366, "height": 900})
    page.goto(BASE + "/ui/rules.html?tenant=SKMZ1&ruleSet=EXAMPLE_PSSB_IDOSOS_ELIGIBILITY", wait_until="networkidle")
    page.locator(".rulecard").first.wait_for()
    page.click("#newRule")
    audit(page, "rule screen")
    page.click("#cancelRule")
    page.goto(page.url, wait_until="networkidle")
    page.locator(".rulecard").first.wait_for()
    keyboard(page, "rule screen", ["pick", "lang", "newRule", "tryBtn"])
    page.set_viewport_size({"width": 375, "height": 812})
    page.wait_for_timeout(400)
    r = page.evaluate(AUDIT_JS)
    record("rule screen at phone width: nothing runs off the side", r["overflow"] <= 0, f"{r['overflow']} px too wide")
    page.screenshot(path=str(HERE / "a11y_rules_375.png"), full_page=False)

    # Officer panel, through the stand-in host.
    page = b.new_page(viewport={"width": 1366, "height": 900})
    page.goto(BASE + "/demo/index.html", wait_until="networkidle")
    page.click("#tab2")
    page.get_by_role("button", name="A grandson can work").click()
    page.click("#submitApp")
    page.locator("#submitOut .pill").wait_for()
    page.click("#tab3")
    page.locator("[data-app]").first.click()
    frame = page.frame(url=lambda u: "/ui/result.html" in u)
    frame.wait_for_selector(".banner")
    audit(frame, "officer panel")
    small = b.new_page(viewport={"width": 375, "height": 812})
    small.goto(BASE + "/ui/result.html", wait_until="networkidle")  # framed context not needed for width
    stored = page.evaluate("() => JSON.stringify(document.getElementById('resultFrame').contentDocument.getElementById('out').innerHTML)")
    small.evaluate("html => { document.getElementById('out').innerHTML = JSON.parse(html); }", stored)
    r = small.evaluate(AUDIT_JS)
    record("officer panel at phone width: nothing runs off the side", r["overflow"] <= 0, f"{r['overflow']} px too wide")
    small.screenshot(path=str(HERE / "a11y_result_375.png"), full_page=True)
    b.close()

passed = sum(x["pass"] for x in results)
(HERE / "a11y_results.json").write_text(json.dumps({"passed": passed, "total": len(results), "checks": results}, indent=2),
                                       encoding="utf-8")
print(f"\n{passed} of {len(results)} checks passed")
sys.exit(0 if passed == len(results) else 1)
