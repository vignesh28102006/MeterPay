"""Run against a fresh Compose stack with Selenium and Chrome installed."""
import os
from selenium import webdriver
from selenium.webdriver.common.by import By
from selenium.webdriver.support.ui import WebDriverWait
from selenium.webdriver.support import expected_conditions as EC

options = webdriver.ChromeOptions()
options.add_argument("--headless=new")
options.add_argument("--window-size=1366,1200")
with webdriver.Chrome(options=options) as browser:
    wait = WebDriverWait(browser, 15)

    def click(css):
        wait.until(EC.element_to_be_clickable((By.CSS_SELECTOR, css))).click()

    def expect(css, value):
        wait.until(EC.text_to_be_present_in_element((By.CSS_SELECTOR, css), value))

    browser.get("http://localhost:8080/")
    browser.find_element(By.NAME, "username").send_keys("acme")
    browser.find_element(By.NAME, "password").send_keys(os.environ["DEMO_PASSWORD"])
    click("button")
    expect("#title", "Acme / Cycle 1")
    expect("#live", "Live")
    viewer = webdriver.Chrome(options=options)
    try:
        viewer.get("http://localhost:8080/")
        viewer.find_element(By.NAME, "username").send_keys("viewer")
        viewer.find_element(By.NAME, "password").send_keys(os.environ["VIEWER_PASSWORD"])
        viewer.find_element(By.CSS_SELECTOR, "button").click()
        WebDriverWait(viewer, 12).until(EC.text_to_be_present_in_element((By.ID,"live"),"Live"))
        assert not viewer.find_elements(By.ID, "controls")
        click("#controls button")
        WebDriverWait(viewer, 12).until(EC.text_to_be_present_in_element((By.ID,"amount"),"$49.00"))
    finally:
        viewer.quit()
    expect("#amount", "$49.00")
    click("#closeCycle")
    wait.until(EC.alert_is_present()).accept()
    expect("#title", "Cycle 2")
    click("#invoices button")
    expect("#invoices td:nth-child(5)", "1")
    click("#invoices button.primary")
    expect("#invoices", "Paid")
    expect("#journal", "Cash")
    browser.save_screenshot("dashboard.png")
