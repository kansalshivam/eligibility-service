"""Records the eligibility demo as a silent video with on-screen captions (no voice).

Needs the service running locally:  java -jar target/eligibility-service-0.1.0.jar --server.port=8099
Run:  python -I tools/record_demo.py <output folder>
Uses the installed Chrome through Playwright; writes a .webm, then converts it to .mp4 with ffmpeg.
Test data only: the registers and licences in the demo are stand-ins.
"""
import os
import shutil
import subprocess
import sys
import time

from playwright.sync_api import sync_playwright

BASE = "http://127.0.0.1:8099/eligibility/demo/index.html"
W, H = 1366, 820
OUT = os.path.abspath(sys.argv[1] if len(sys.argv) > 1 else ".")

CARD_CSS = """
body{margin:0;height:100vh;display:flex;align-items:center;justify-content:center;background:#0f2742;
     font:22px/1.5 'Segoe UI',system-ui,sans-serif;color:#fff}
.c{max-width:1050px;padding:40px}
h1{font-size:44px;margin:0 0 10px} h2{font-size:30px;margin:0 0 18px;color:#9cc3ee}
.k{display:grid;grid-template-columns:repeat(3,1fr);gap:16px;margin:18px 0}
.k div{background:#173a60;border-radius:12px;padding:16px 18px;font-size:19px}
.k b{display:block;font-size:22px;margin-bottom:4px;color:#fff}
ul{margin:8px 0 0 0;padding-left:26px} li{margin:6px 0}
.s{color:#b8c7d9;font-size:18px;margin-top:20px}
.ok{color:#7fd49a}.no{color:#ff9a92}.chk{color:#ffd27a}
"""

CAPTION_JS = """
([t, s]) => {
  let b = document.getElementById('__cap');
  if (!b) {
    b = document.createElement('div'); b.id = '__cap';
    b.style.cssText = 'position:fixed;left:50%;transform:translateX(-50%);bottom:18px;z-index:99999;max-width:1180px;' +
      'width:calc(100% - 60px);background:rgba(15,39,66,.94);color:#fff;border-radius:12px;padding:12px 20px;' +
      'font:17px/1.45 Segoe UI,system-ui,sans-serif;box-shadow:0 6px 24px rgba(0,0,0,.25)';
    document.body.appendChild(b);
  }
  b.innerHTML = '<div style="font-weight:700;font-size:19px;color:#9cc3ee;margin-bottom:2px">' + t + '</div>' + s;
  document.body.style.paddingBottom = '150px';
}
"""


def card(page, html, hold):
    page.set_content(f"<html><head><style>{CARD_CSS}</style></head><body><div class='c'>{html}</div></body></html>")
    time.sleep(hold)


def cap(page, title, text, hold=0.0):
    page.evaluate(CAPTION_JS, [title, text])
    time.sleep(hold)


def flash(page, locator):
    locator.scroll_into_view_if_needed()
    locator.evaluate("e => { e.__o = e.style.outline; e.style.outline = '4px solid #f5a623'; e.style.outlineOffset = '2px'; }")
    time.sleep(0.7)
    locator.evaluate("e => { e.style.outline = e.__o || ''; }")


def click(page, locator, pause=0.6):
    flash(page, locator)
    locator.click()
    time.sleep(pause)


def pick_service(page, code):
    flash(page, page.locator("#svc"))
    page.select_option("#svc", code)
    time.sleep(1.0)


def preset(page, text):
    click(page, page.locator("#presets button", has_text=text), 0.9)


def show_result(page, hold=3.0, scroll=True):
    page.locator("#result").scroll_into_view_if_needed()
    time.sleep(hold)
    if scroll:
        for _ in range(4):
            page.mouse.wheel(0, 260)
            time.sleep(0.9)
    page.evaluate("window.scrollTo({top:0, behavior:'smooth'})")
    time.sleep(1.0)


def main():
    os.makedirs(OUT, exist_ok=True)
    vid_dir = os.path.join(OUT, "_raw")
    shutil.rmtree(vid_dir, ignore_errors=True)
    with sync_playwright() as p:
        browser = p.chromium.launch(channel="chrome", headless=True)
        ctx = browser.new_context(viewport={"width": W, "height": H}, record_video_dir=vid_dir,
                                  record_video_size={"width": W, "height": H}, device_scale_factor=1)
        page = ctx.new_page()

        # ---- 1. What it is ----
        card(page, """<h1>Eligibility building block</h1><h2>for DIGIT 3.0: one service for LnP licences and Studio services</h2>
          <p>Answers <b>"does this applicant qualify, and if not, why?"</b> for any service, from rules the account writes.</p>
          <p class='s'>Local prototype. Test data only: the registers and licences shown are stand-ins. Nothing is deployed.</p>""", 6)
        card(page, """<h2>How a rule is checked: three kinds</h2>
          <div class='k'><div><b>From the answers</b>a condition on what the applicant filled in ("purpose is slaughter, so the destination must be a slaughterhouse")</div>
          <div><b>By asking the register</b>a yes/no question to the system that keeps the record (DIGIT Registry, or LnP for licences it issued). Only yes/no comes back.</div>
          <div><b>By an officer</b>things no system can know (ownership, a site visit, community identification)</div></div>
          <h2>Three answers, never a silent yes or no</h2>
          <div class='k'><div><b class='ok'>Eligible</b>every rule met</div><div><b class='no'>Not eligible</b>a rule not met, with the reason and the next step</div>
          <div><b class='chk'>A person needs to check</b>an officer point, a missing answer, or a register that can't be reached</div></div>""", 13)
        card(page, """<h2>Two moments</h2><ul>
          <li><b>Check before applying</b>: the citizen sees what would stop them. Guidance only, never a decision.</li>
          <li><b>Check at submit</b>: the check that counts; LnP or Studio stores the result with the application.</li></ul>
          <h2 style='margin-top:26px'>Rules live in MDMS, one versioned set per service</h2><ul>
          <li>All <b>29 Mozambique licence types</b> already have rule sets (114 eligibility lines from the templates and forms).</li>
          <li>Each rule says where it comes from (law, article), in every language of the account.</li></ul>""", 11)

        # ---- 2. Animal movement ----
        page.goto(BASE + "?rec=1")
        page.wait_for_selector("#svc option", state="attached")
        time.sleep(1.2)
        cap(page, "The demo page", "Pick a service, fill the answers (or use a ready example), and run a check. "
            "Only the questions the rules need are asked, using the form's own wording.", 4.5)
        flash(page, page.locator("#svc"))
        cap(page, "29 licence types + 1 benefit example", "Every Mozambique licence type has its rules. Start with live animal movement.", 3)
        pick_service(page, "ANIMAL_MOVEMENT")
        cap(page, "Live animal movement licence", "Its rules: owner's authority (officer); no restricted zone (answer); origin district not under "
            "restriction on the movement date (register); slaughter goes to a registered slaughterhouse (answer + register); "
            "a commercial transporter is registered on that date (register).", 6)
        preset(page, "Slaughter, registered slaughterhouse")
        cap(page, "Example: cattle for slaughter", "The form is filled from the example: slaughterhouse MZ-SH-0001, transporter MZ-TR-0001.", 3)
        click(page, page.locator("#sub"))
        cap(page, "Result at submit: a person needs to check", "The registers confirmed the slaughterhouse and the transporter, and the district "
            "is not restricted. Only the owner's authority is left, so it goes to the officer. Each rule shows which facts it used, never their values.", 1)
        show_result(page, 3.5)

        preset(page, "Slaughterhouse registration ended")
        click(page, page.locator("#sub"))
        cap(page, "Slaughterhouse registration ended", "The register says MZ-SH-0002 is no longer active on the movement date, so this "
            "rule is not met: not eligible, with the reason and what to do next.", 1)
        show_result(page, 3.5)

        preset(page, "District under restriction")
        click(page, page.locator("#pre"))
        cap(page, "Check before applying: district under restriction", "The restriction list is a register with dates: restricted from "
            "1 Nov 2026 to 31 Jan 2027. A movement on 5 Dec falls inside it. Before applying this is guidance only, not a decision.", 1)
        show_result(page, 3.5)

        preset(page, "Transporter number missing")
        click(page, page.locator("#sub"))
        cap(page, "A missing answer never refuses anyone", "Commercial transport was chosen but no registration number was given. The rule "
            "can't be decided, so it says 'to check' and asks for the missing question. The same happens if a register is down.", 1)
        show_result(page, 3.5)

        click(page, page.locator("#plg"), 1.0)
        cap(page, "As DIGIT Studio's plug-in", "Studio calls the block through its existing plug-in system (the one fees use). Studio gets "
            "SUCCESS or FAILURE plus reasons to show the applicant. Open officer points don't block by default (a setting).", 5)

        # ---- 3. Licence depends on licence ----
        pick_service(page, "HE_PROGRAMME")
        cap(page, "A licence that needs another licence", "A higher-education programme needs a valid institution licence. The block asks "
            "LnP itself: is that licence approved and in date? LnP decides what the caller may see.", 4)
        preset(page, "Institution licence valid")
        click(page, page.locator("#sub"))
        show_result(page, 3.0, scroll=False)
        preset(page, "Institution licence suspended")
        click(page, page.locator("#sub"))
        cap(page, "Institution licence suspended", "The same check against a suspended licence: not met. 13 Mozambique licences depend "
            "on another licence this way.", 1)
        show_result(page, 3.5, scroll=False)

        pick_service(page, "CASHEW")
        cap(page, "From the form answers", "Cashew operator: dry raised storage, calibrated scales, records kept. These come straight "
            "from the licence form; the rest stays with the officer.", 3)
        preset(page, "Scales not calibrated")
        click(page, page.locator("#sub"))
        show_result(page, 3.5, scroll=False)

        # ---- 4. Benefit example ----
        card(page, """<h2>Not only licences: a benefit example (Studio)</h2>
          <p>Basic social subsidy for older people, Mozambique (run by INAS).</p><ul>
          <li><b>60 or over</b>, worked out from the date of birth (a person is 60 on their 60th birthday)</li>
          <li><b>No other household member able to work</b>, checked for every member of the household list</li>
          <li><b>Household verified as poor</b> in the social register (asked of the register, with dates)</li>
          <li><b>Identified by the community</b>: an officer checks</li></ul>
          <p class='s'>Example for review: criteria as publicly reported, to confirm with INAS. The register is a stand-in.</p>""", 11)
        page.goto(BASE + "?rec=2")
        page.wait_for_selector("#svc option", state="attached")
        time.sleep(1)
        pick_service(page, "EXAMPLE_PSSB_IDOSOS")
        preset(page, "Aged 76, spouse cannot work, verified")
        cap(page, "Aged 76, spouse cannot work", "The household is a list: one row per person, 'able to work' ticked or not.", 2.5)
        click(page, page.locator("#sub"))
        cap(page, "All system checks met", "Age from the date of birth, every member checked, the register confirms the verification. "
            "Only the community identification is left for the officer.", 1)
        show_result(page, 3.0)
        preset(page, "A grandson can work")
        click(page, page.locator("#sub"))
        cap(page, "A grandson can work", "One member of the list is able to work, so 'no other member able to work' is not met.", 1)
        show_result(page, 3.0)
        preset(page, "Turns 60 tomorrow")
        click(page, page.locator("#pre"))
        cap(page, "Turns 60 tomorrow", "The date of birth is 60 years ago tomorrow, so today the applicant is 59: not met. Tomorrow the "
            "same answers pass, with no stored age to go stale.", 1)
        show_result(page, 3.0, scroll=False)
        preset(page, "Poverty verification expired")
        click(page, page.locator("#sub"))
        cap(page, "Verification expired", "The register has a record for this household, but it ended on 31 Dec 2025. A record only counts "
            "if it is active on the date checked.", 1)
        show_result(page, 3.0)

        # ---- 5. Officer view ----
        preset(page, "A grandson can work")
        click(page, page.locator("#officer"), 0.3)
        click(page, page.locator("#sub"))
        cap(page, "Officer view", "Open points first, as a tick list with where each rule comes from; then what the system already "
            "checked; then rules that don't apply to this application. The system never decides an officer point.", 1)
        show_result(page, 3.5)
        page.locator("#result .todo input").first.check()
        time.sleep(1.5)

        # ---- 6. Portuguese ----
        flash(page, page.locator("#lang"))
        page.select_option("#lang", "pt")
        time.sleep(1.5)
        preset(page, "76 anos")
        click(page, page.locator("#sub"))
        cap(page, "Every message in the account's languages", "Portuguese here; English, Portuguese and French for the block's own "
            "messages, and the rules in whatever languages the rule set has.", 1)
        show_result(page, 3.0)
        page.select_option("#lang", "en")
        time.sleep(0.8)
        click(page, page.locator("#officer"), 0.3)

        # ---- 7. Rule editor ----
        pick_service(page, "EXAMPLE_PSSB_IDOSOS")
        preset(page, "Aged 76, spouse cannot work, verified")
        click(page, page.locator("#tabEd"), 1.5)
        cap(page, "Rule editor: the rules are data", "The published rule set opens as a draft. Each rule: kind, label, the check, the "
            "reason when not met, the next step and the source. Problems are checked as you type.", 1)
        page.locator("#draft").scroll_into_view_if_needed()
        for _ in range(6):
            page.locator("#draft").evaluate("e => e.scrollBy(0, 120)")
            time.sleep(0.7)
        page.locator("#draft").evaluate("e => e.scrollTo(0, 0)")
        time.sleep(1)
        cap(page, "Add a rule from a small form", "Example: 'Has lived in Mozambique for at least a year' = days since the residence "
            "date is 365 or more.", 1)
        for sel, val in [("#nr_id", "R5_RESIDENT_ONE_YEAR"), ("#nr_label", "Has lived in Mozambique for at least a year"),
                         ("#nr_field", "residentSince")]:
            flash(page, page.locator(sel))
            page.fill(sel, "")
            page.locator(sel).type(val, delay=35)
        page.select_option("#nr_fn", "daysSince")
        page.select_option("#nr_op", "greaterThanOrEqual")
        page.locator("#nr_value").fill("")
        page.locator("#nr_value").type("365", delay=60)
        page.locator("#nr_fail").type("Has lived here less than a year.", delay=30)
        click(page, page.locator("#addRuleBtn"), 1.5)
        page.locator("#findings").evaluate("e => e.scrollIntoView({block: 'start'})")
        cap(page, "Checks on the draft", "Publishable, with two warnings: no next step and no source for the new rule. Warnings don't "
            "block; errors do.", 4.5)
        page.locator("#draft").evaluate("e => { e.value = e.value.replace('\"daysSince\"', '\"daysAgo\"'); e.dispatchEvent(new Event('input')); }")
        time.sleep(1.6)
        page.locator("#findings").evaluate("e => e.scrollIntoView({block: 'start'})")
        cap(page, "A mistake blocks publishing", "A misspelt function ('daysAgo') is an error: the draft cannot be published until it's fixed. "
            "The editor names the allowed ones.", 4.5)
        page.locator("#draft").evaluate("e => { e.value = e.value.replace('\"daysAgo\"', '\"daysSince\"'); e.dispatchEvent(new Event('input')); }")
        time.sleep(1.4)
        click(page, page.locator("#tryDraft"), 1.2)
        page.locator("#tryResult").evaluate("e => e.previousElementSibling.scrollIntoView({block: 'start'})")
        cap(page, "Try the draft on the answers", "The new rule has no answer yet, so it says 'to check'. A draft only ever gives "
            "guidance; it can never decide a real application.", 1)
        time.sleep(3)
        for _ in range(4):
            page.mouse.wheel(0, 280)
            time.sleep(1.0)

        # ---- 8. Under the hood and results ----
        card(page, """<h2>How LnP and Studio use it</h2><ul>
          <li><b>Studio</b>: through its existing plug-in system, by configuration. One small addition asked: a <i>reasons</i> field, so the applicant sees why a step was blocked.</li>
          <li><b>LnP</b>: one extra check in the apply step (after the category check), off by default, and one column to keep the result with the application.</li>
          <li><b>Registers</b>: the DIGIT 3.0 Registry, with the caller's own token. Only yes/no comes back; nothing about the person is stored.</li>
          <li><b>Rules</b>: MDMS v2 schema <i>Eligibility.RuleSet</i>, versioned per service and per account.</li></ul>""", 11)
        card(page, """<h2>How it was tested</h2><ul>
          <li><b>62 automatic tests</b>, all passing: every operator and calculation, every rule set against its real form, register and LnP contracts, API, Studio plug-in.</li>
          <li><b>Kubernetes</b> with the real chart on the DIGIT 3.0 common chart: 27 of 27 (install, pod killed, upgrade, rollback).</li>
          <li><b>Security scan</b> of the image: 0 critical, 0 high, no secrets.</li>
          <li>Demo reviewed screen by screen in English and Portuguese; 8 faults found and fixed.</li></ul>
          <h2 style='margin-top:24px'>Each open decision is a setting</h2><ul>
          <li>Which registers exist per country · whether open points block at submit · Studio and LnP hooks · when it goes to test-lts.</li></ul>""", 12)

        page.close()
        ctx.close()
        browser.close()

    raw = [f for f in os.listdir(vid_dir) if f.endswith(".webm")][0]
    mp4 = os.path.join(OUT, "Eligibility block - demo.mp4")
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", os.path.join(vid_dir, raw), "-c:v", "libx264", "-preset",
                    "medium", "-crf", "24", "-pix_fmt", "yuv420p", "-movflags", "+faststart", "-an", mp4], check=True)
    shutil.rmtree(vid_dir, ignore_errors=True)
    print("written", mp4)


if __name__ == "__main__":
    main()
