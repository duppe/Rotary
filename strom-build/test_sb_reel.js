const { chromium } = require('playwright');
const { spawnSync } = require('child_process');
const fs = require('fs');

const target = 'https://www.sb.no/vis/reels/reels?selected=80-73-49617';

function parseAttrs(s) {
  const out = {};
  const re = /([A-Z0-9-]+)=("[^"]*"|[^,]*)/g;
  let m;
  while ((m = re.exec(s))) {
    let v = m[2];
    if (v.startsWith('"') && v.endsWith('"')) v = v.slice(1,-1);
    out[m[1]] = v;
  }
  return out;
}

async function main() {
  const candidates = ['/usr/bin/google-chrome','/usr/bin/google-chrome-stable','/usr/bin/chromium','/usr/bin/chromium-browser'];
  const executablePath = candidates.find(p => fs.existsSync(p));
  if (!executablePath) throw new Error('No system Chrome/Chromium found');
  console.log('CHROME_BIN', executablePath);
  const browser = await chromium.launch({headless:true, executablePath, args:['--no-sandbox','--disable-dev-shm-usage']});
  const context = await browser.newContext({
    userAgent: 'Mozilla/5.0 (Linux; Android 14; SM-F971B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36'
  });
  const page = await context.newPage();
  const mediaUrls = new Set();

  page.on('request', req => {
    const u = req.url();
    if (/\.m3u8(?:[?#]|$)/i.test(u) || /\.mp4(?:[?#]|$)/i.test(u) || /\.ts(?:[?#]|$)/i.test(u)) {
      mediaUrls.add(u);
      console.log('MEDIA_REQUEST', u);
    }
  });
  page.on('response', res => {
    const u = res.url();
    const ct = (res.headers()['content-type'] || '').toLowerCase();
    if (/\.m3u8(?:[?#]|$)/i.test(u) || ct.includes('mpegurl')) {
      mediaUrls.add(u);
      console.log('HLS_RESPONSE', res.status(), u, ct);
    }
  });

  console.log('NAVIGATE', target);
  const resp = await page.goto(target, {waitUntil:'domcontentloaded', timeout:60000});
  console.log('PAGE_STATUS', resp ? resp.status() : 'none');
  await page.waitForTimeout(5000);

  for (const label of ['Godta alle','Godta','Aksepter alle','Accept all','Tillat alle']) {
    try {
      const b = page.getByRole('button', {name:new RegExp(label,'i')}).first();
      if (await b.isVisible({timeout:1000})) {
        await b.click({timeout:2000});
        console.log('CLICKED_CONSENT', label);
        break;
      }
    } catch {}
  }

  await page.waitForTimeout(3000);
  const vids = await page.locator('video').count();
  console.log('VIDEO_COUNT', vids);
  for (let i=0;i<vids;i++) {
    try {
      await page.locator('video').nth(i).evaluate(v => { v.muted=true; const p=v.play(); if (p) p.catch(()=>{}); });
    } catch {}
  }
  // click likely reel/video center if needed
  try { await page.locator('video').first().click({position:{x:100,y:100}, timeout:3000}); } catch {}
  await page.waitForTimeout(15000);

  const ua = await page.evaluate(() => navigator.userAgent);
  const referer = target;

  console.log('FOUND_MEDIA_COUNT', mediaUrls.size);

  let masterUrl = null, masterText = null;
  for (const u of [...mediaUrls]) {
    if (!/\.m3u8(?:[?#]|$)/i.test(u)) continue;
    try {
      const r = await context.request.get(u, {headers:{referer}});
      const txt = await r.text();
      console.log('PLAYLIST_PROBE', r.status(), u, txt.slice(0,80).replace(/\n/g,' '));
      if (txt.includes('#EXT-X-STREAM-INF') && txt.includes('#EXT-X-MEDIA')) {
        masterUrl = u; masterText = txt; break;
      }
      if (!masterUrl && txt.includes('#EXTM3U')) { masterUrl = u; masterText = txt; }
    } catch (e) { console.log('PLAYLIST_ERROR', u, String(e)); }
  }
  if (!masterUrl || !masterText) throw new Error('No usable HLS playlist found');

  console.log('CHOSEN_MASTER', masterUrl);
  const base = new URL(masterUrl);
  const audioGroups = new Map();
  const variants = [];
  const lines = masterText.replace(/\r\n/g,'\n').replace(/\r/g,'\n').split('\n');
  let pending = null;
  for (const raw of lines) {
    const t = raw.trim();
    if (t.startsWith('#EXT-X-MEDIA:')) {
      const a = parseAttrs(t.slice(t.indexOf(':')+1));
      if ((a.TYPE||'').toUpperCase()==='AUDIO' && a['GROUP-ID'] && a.URI) {
        audioGroups.set(a['GROUP-ID'], new URL(a.URI, base).href);
      }
    } else if (t.startsWith('#EXT-X-STREAM-INF:')) {
      pending = parseAttrs(t.slice(t.indexOf(':')+1));
    } else if (t && !t.startsWith('#') && pending) {
      variants.push({
        video:new URL(t, base).href,
        audioGroup: pending.AUDIO || '',
        bandwidth: Number(pending.BANDWIDTH||0)
      });
      pending = null;
    }
  }
  variants.sort((a,b)=>b.bandwidth-a.bandwidth);
  const chosen = variants[0];
  if (!chosen) throw new Error('No video variant');
  const audio = audioGroups.get(chosen.audioGroup);
  if (!audio) throw new Error('No matching audio rendition for group '+chosen.audioGroup);
  console.log('VIDEO_URL', chosen.video);
  console.log('AUDIO_URL', audio);

  // Validate both playlists directly
  for (const [kind,u] of [['video',chosen.video],['audio',audio]]) {
    const r = await context.request.get(u, {headers:{referer}});
    const txt = await r.text();
    console.log(kind.toUpperCase()+'_PLAYLIST', r.status(), txt.slice(0,120).replace(/\n/g,' '));
    if (!txt.includes('#EXTM3U')) throw new Error(kind+' playlist is not HLS');
  }

  // Mirror the Android app: only cookies applicable to the selected media URLs.
  const mediaCookies = await context.cookies(chosen.video, audio);
  let cookieHeader = mediaCookies.map(c=>c.name+'='+c.value).join('; ');
  if (cookieHeader.length > 4096) cookieHeader = '';
  console.log('MEDIA_COOKIE_BYTES', Buffer.byteLength(cookieHeader));
  const hdr = ['Referer: '+referer, cookieHeader ? 'Cookie: '+cookieHeader : ''].filter(Boolean).join('\r\n')+'\r\n';
  const out = '/tmp/sb-reel-test.mkv';
  const args = ['-hide_banner','-loglevel','warning',
    '-user_agent',ua,'-headers',hdr,'-i',chosen.video,
    '-user_agent',ua,'-headers',hdr,'-i',audio,
    '-t','20','-map','0:v:0','-map','1:a:0','-c','copy','-y',out];
  console.log('RUN_FFMPEG', 'ffmpeg', args.map((x,i)=>i===args.indexOf(hdr)?'<headers>':x).join(' '));
  const ff = spawnSync('ffmpeg', args, {encoding:'utf8', timeout:120000});
  console.log('FFMPEG_EXIT', ff.status);
  console.log('FFMPEG_STDERR', (ff.stderr||'').slice(-4000));
  if (ff.status !== 0) throw new Error('ffmpeg failed');

  const fp = spawnSync('ffprobe',['-v','error','-show_entries','stream=codec_type,codec_name','-of','json',out],{encoding:'utf8'});
  console.log('FFPROBE_EXIT', fp.status);
  console.log('FFPROBE', fp.stdout);
  if (fp.status !== 0) throw new Error('ffprobe failed');
  const data = JSON.parse(fp.stdout);
  const types = new Set((data.streams||[]).map(s=>s.codec_type));
  if (!types.has('video') || !types.has('audio')) throw new Error('Output missing video or audio');
  const st = fs.statSync(out);
  console.log('OUTPUT_BYTES', st.size);
  if (st.size < 100000) throw new Error('Output suspiciously small');
  console.log('SB_INTEGRATION_TEST_PASS');
  await browser.close();
}

main().catch(e=>{ console.error('SB_INTEGRATION_TEST_FAIL', e && e.stack || e); process.exit(1); });