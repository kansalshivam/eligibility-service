"""Takes the demo screenshots shared with the review (service running on port 8099). Test data only.
Usage: python -I tools/take_screens.py <output folder>"""
import os
import sys
import time

from playwright.sync_api import sync_playwright

BASE = "http://127.0.0.1:8099/eligibility/demo/index.html"
OUT = os.path.abspath(sys.argv[1] if len(sys.argv) > 1 else ".")


def shot(page, name):
    page.evaluate("window.scrollTo(0,0)")
    time.sleep(0.6)
    page.screenshot(path=os.path.join(OUT, name + ".png"), full_page=True)


def main():
    os.makedirs(OUT, exist_ok=True)
    with sync_playwright() as p:
        b = p.chromium.launch(channel="chrome", headless=True)
        page = b.new_page(viewport={"width": 1280, "height": 900})
        page.goto(BASE)
        page.wait_for_selector("#svc option", state="attached")
        time.sleep(1)

        def run(service, preset, button, officer=False):
            page.select_option("#svc", service)
            page.locator("#presets button", has_text=preset).click()
            if page.locator("#officer").is_checked() != officer:
                page.locator("#officer").click()
            page.locator(button).click()
            time.sleep(1)

        run("ANIMAL_MOVEMENT", "Slaughter, registered slaughterhouse", "#sub")
        shot(page, "1 Animal movement - registers checked")
        run("ANIMAL_MOVEMENT", "District under restriction", "#pre")
        shot(page, "2 Animal movement - district under restriction")
        run("EXAMPLE_PSSB_IDOSOS", "A grandson can work", "#sub", officer=True)
        shot(page, "3 Benefit example - officer view")
        page.select_option("#lang", "pt")
        time.sleep(0.8)
        run("EXAMPLE_PSSB_IDOSOS", "76 anos", "#sub", officer=False)
        shot(page, "4 Benefit example - Portuguese")
        page.select_option("#lang", "en")
        time.sleep(0.8)
        run("EXAMPLE_PSSB_IDOSOS", "Aged 76", "#pre")
        page.select_option("#svc", "EXAMPLE_PSSB_IDOSOS")
        page.locator("#presets button", has_text="Aged 76").click()
        page.locator("#tabEd").click()
        time.sleep(1)
        page.fill("#nr_id", "R5_RESIDENT_ONE_YEAR")
        page.fill("#nr_label", "Has lived in Mozambique for at least a year")
        page.fill("#nr_field", "residentSince")
        page.select_option("#nr_fn", "daysSince")
        page.select_option("#nr_op", "greaterThanOrEqual")
        page.fill("#nr_value", "365")
        page.fill("#nr_fail", "Has lived here less than a year.")
        page.locator("#addRuleBtn").click()
        time.sleep(1.2)
        page.locator("#tryDraft").click()
        time.sleep(1.2)
        shot(page, "5 Rule editor - new rule checked and tried")
        page.locator("#tabApp").click()
        page.select_option("#svc", "EXAMPLE_PSSB_IDOSOS")
        page.fill("#f_applicantDateOfBirth", "")
        page.fill("#f_householdRegistryId", "MZ-HH-0001")
        page.locator("#pre").click()
        time.sleep(1)
        shot(page, "6 Missing answer - to check, never refused")
        b.close()
    print("written to", OUT)


if __name__ == "__main__":
    main()
