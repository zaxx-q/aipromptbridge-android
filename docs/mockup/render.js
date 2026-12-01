const { chromium } = require('playwright');
const fs = require('fs');
const OUT = process.argv[2] || 'out';
const names = {
  settings: 'settings_screen', edit: 'feature_text_edit', chat: 'feature_chat',
  snipsel: 'feature_snip_selection', snipsheet: 'feature_snip', actions: 'feature_prompt_editor',
  history: 'history_screen', hdetail: 'history_detail', lightsettings: 'theme_light_settings', lightedit: 'theme_light_edit',
};
(async () => {
  fs.mkdirSync(OUT, { recursive: true });
  const b = await chromium.launch();
  const p = await b.newPage({ viewport: { width: 1480, height: 1000 }, deviceScaleFactor: 2 });
  p.on('console', m => { if (m.type() === 'error') console.log('console error:', m.text()); });
  p.on('pageerror', e => console.log('pageerror:', e.message));
  await p.goto('file://' + __dirname + '/mock.html');
  await p.evaluate(() => document.fonts.ready);
  await p.addStyleTag({ content: 'html,body{background:transparent!important}.phone{box-shadow:none!important}' });
  await p.waitForTimeout(600);
  for (const [n, file] of Object.entries(names)) {
    await p.locator(`[data-n="${n}"] .phone`).screenshot({ path: `${OUT}/${file}.png`, omitBackground: true });
  }
  // contact sheet for my own review
  await p.addStyleTag({ content: 'body{background:#161824!important}' });
  await p.screenshot({ path: `${OUT}/_board.png`, fullPage: true });
  await b.close();
})();
