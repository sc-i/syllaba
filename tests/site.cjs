// Optional browser regression. Build with python3 scripts/site.py first, then
// run node tests/site.cjs with playwright-core and Chromium available locally.
'use strict';
const assert = require('node:assert/strict');
const path = require('node:path');
const { pathToFileURL } = require('node:url');
const { chromium } = require('playwright-core');
const site = pathToFileURL(path.resolve(__dirname, '../build/pages/index.html'));
site.hash = 'languages';

async function check(browser, width, font, colorScheme) {
  const page = await browser.newPage({
    locale: 'ru', colorScheme, reducedMotion: 'reduce', viewport: { width, height: 800 },
  });
  const failures = [];
  page.on('pageerror', err => failures.push(err.message));
  page.on('console', line => { if (line.type() === 'error') failures.push(line.text()); });
  await page.route(/^https?:/, route => {
    failures.push(route.request().url());
    return route.abort();
  });
  await page.goto(site.href);
  assert.ok(await page.locator('#languages').evaluate(el => el.open));
  await page.evaluate(size => {
    document.documentElement.style.fontSize = size + 'px';
    document.querySelectorAll('details').forEach(el => { el.open = true; });
  }, font);
  for (const lang of ['ru', 'en']) {
    await page.locator('[data-lang="' + lang + '"]').click();
    assert.equal(await page.locator('html').getAttribute('lang'), lang);
    let first;
    for (const step of ['0', '1', '2']) {
      const current = page.locator('[data-frame="' + step + '"]');
      await current.click();
      assert.equal(await current.getAttribute('aria-pressed'), 'true');
      assert.equal(await page.locator('#preview').getAttribute('data-step'), step);
      const layout = await page.evaluate(() => ({
        width: document.documentElement.scrollWidth,
        overflow: [...document.querySelectorAll('body *:not(svg *)')].filter(el =>
          el.clientWidth && getComputedStyle(el).display !== 'inline' &&
          el.scrollWidth > el.clientWidth + 1).map(el => el.id || el.tagName),
        controls: [...document.querySelectorAll('.transport button')].map(el =>
          [el.offsetLeft, el.offsetTop]),
      }));
      assert.ok(layout.width <= width + 1, 'Horizontal scroll at ' + width);
      assert.deepEqual(layout.overflow, []);
      if (!first) first = layout.controls;
      assert.deepEqual(layout.controls, first, 'Controls moved between steps');
    }
    assert.equal(await page.locator('#phrase').textContent(),
      lang === 'ru' ? 'Встретимся в семь.' : 'Meet me at seven.');
  }
  const trace = () => page.locator('#threads path').first().getAttribute('d');
  const still = await trace();
  await page.locator('#play').press('Enter');
  await page.waitForTimeout(200);
  assert.equal(await trace(), still);
  assert.equal(await page.evaluate(() => document.getAnimations().length), 0);
  await page.emulateMedia({ reducedMotion: 'no-preference' });
  await page.waitForFunction(d => document.querySelector('#threads path').getAttribute('d') !== d, still);
  await page.locator('#play').press('Space');
  const paused = await trace();
  await page.waitForTimeout(200);
  assert.equal(await trace(), paused);
  await page.reload();
  assert.equal(await page.locator('html').getAttribute('lang'), 'en');
  assert.deepEqual(failures, []);
  await page.close();
}

(async () => {
  const browser = await chromium.launch({ executablePath: process.env.SITE_CHROMIUM });
  try {
    for (const width of [320, 360, 768, 1280]) {
      for (const font of [16, 32]) {
        for (const theme of ['dark', 'light']) await check(browser, width, font, theme);
      }
    }
    console.log('PASS site layout, language, keyboard, reduced motion and offline preview');
  } finally {
    await browser.close();
  }
})().catch(err => { console.error(err); process.exitCode = 1; });
