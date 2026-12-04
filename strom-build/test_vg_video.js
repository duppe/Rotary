const { chromium } = require('playwright');
const { spawnSync } = require('child_process');
const fs = require('fs');

const target = 'https://www.vg.no/video/420241/siste-nytt-store-om-budsjettkaoset';

async function main() {
  const browser = await chromium.launch({headless:true, executablePath: ['/usr/bin/google-chrome','/usr/bin/google-chrome-stable','/usr/bin/chromium'].find(p=>fs.existsSync(p)), args:['--no-sandbox','--disable-dev-shm-usage']});
  const context = await browser.newContext({
    userAgent:'Mozilla/5.0 (Linux; Android 14; SM-F971B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36'
  });
  const page = await context.newPage();
  const hits=[];
  page.on('request', req => {
    const u=req.url();
    if (/\.m3u8(?:[?#]|$)/i.test(u) || /\.mp4(?:[?#]|$)/i.test(u) || /\.ts(?:[?#]|$)/i.test(u)) {
      hits.push({type:'request',url:u,method:req.method(),headers:req.headers()});
      console.log('MEDIA_REQ', req.method(), u);
    }
  });
  page.on('response', async res => {
    const u=res.url(); const ct=(res.headers()['content-type']||'').toLowerCase();
    if (/\.m3u8(?:[?#]|$)/i.test(u) || /\.mp4(?:[?#]|$)/i.test(u) || ct.includes('mpegurl') || ct.startsWith('video/')) {
      console.log('MEDIA_RES', res.status(), ct, u);
      hits.push({type:'response',url:u,status:res.status(),contentType:ct});
    }
  });

  try {
    const api = await context.request.get('https://svp.vg.no/svp/api/v1/vgtv/assets/420241?appName=vgtv-frontend&deviceType=desktop');
    const j = await api.json();
    console.log('ASSET_STATUS', api.status());
    console.log('ASSET_STREAMURLS', JSON.stringify(j.streamUrls || null));
  } catch (e) { console.log('ASSET_ERR', String(e)); }

  console.log('NAV', target);
  const resp=await page.goto(target,{waitUntil:'domcontentloaded',timeout:60000});
  console.log('PAGE_STATUS', resp&&resp.status());
  await page.waitForTimeout(5000);

  for (const label of ['Godta alle','Godta','Aksepter alle','Accept all','Tillat alle']) {
    try {
      const b=page.getByRole('button',{name:new RegExp(label,'i')}).first();
      if(await b.isVisible({timeout:1000})){await b.click(); console.log('CONSENT',label); break;}
    } catch {}
  }

  await page.waitForTimeout(3000);
  console.log('VIDEO_COUNT', await page.locator('video').count());
  try {
    await page.locator('video').first().evaluate(v=>{v.muted=true; const p=v.play(); if(p)p.catch(()=>{});});
  } catch {}
  try { await page.locator('button').filter({hasText:/play|spill/i}).first().click({timeout:2000}); } catch {}
  await page.waitForTimeout(15000);

  const uniq=[...new Set(hits.map(h=>h.url))];
  console.log('UNIQ_COUNT',uniq.length);
  let chosen=null;
  for(const u of uniq){
    if(!/\.m3u8(?:[?#]|$)/i.test(u) && !/\.mp4(?:[?#]|$)/i.test(u)) continue;
    try{
      const r=await context.request.get(u,{headers:{referer:target}});
      const body=await r.body();
      const txt=body.toString('utf8');
      console.log('PROBE',r.status(),r.headers()['content-type']||'',u,'LEN',body.length,'HEAD',txt.slice(0,80).replace(/\n/g,' '));
      if(r.status()===200 && (/\.mp4(?:[?#]|$)/i.test(u) || txt.includes('#EXTM3U'))) {
        chosen={url:u,headers:r.headers(),isHls:txt.includes('#EXTM3U')};
        if(chosen.isHls) break;
      }
    }catch(e){console.log('PROBE_ERR',u,String(e));}
  }
  if(!chosen) throw new Error('No usable media URL found');
  console.log('CHOSEN',chosen.url,'HLS',chosen.isHls);
  if (chosen.isHls) {
    try {
      const mr = await context.request.get(chosen.url,{headers:{referer:target}});
      const mt = await mr.text();
      console.log('MASTER_TEXT', mt.replace(/\n/g,' | '));
      const base = new URL(chosen.url);
      for (const line of mt.replace(/\r/g,'').split('\n')) {
        const t=line.trim();
        if (!t || t.startsWith('#') || !t.includes('.m3u8')) continue;
        const vu=new URL(t,base).href;
        const vr=await context.request.get(vu,{headers:{referer:target}});
        const vb=await vr.body();
        const vtxt=vb.toString('utf8');
        console.log('VARIANT_PROBE',vr.status(),vr.headers()['content-type']||'',vu,'LEN',vb.length,'HEAD',vtxt.slice(0,50).replace(/\n/g,' '));
        const segLine=vtxt.replace(/\r/g,'').split('\n').map(x=>x.trim()).find(x=>x && !x.startsWith('#'));
        if(segLine){
          const su=new URL(segLine,vu).href;
          const sr=await context.request.get(su,{headers:{referer:target}});
          const sb=await sr.body();
          console.log('SEGMENT_PROBE',sr.status(),sr.headers()['content-type']||'',su,'LEN',sb.length);
        }
      }
    } catch(e) { console.log('VARIANT_PROBE_ERR',String(e)); }
  }
  try {
    const appCtx = await require('playwright').request.newContext({
      userAgent:'StreamSaver/1.0 (Android)',
      extraHTTPHeaders:{'Accept':'*/*'}
    });
    const ar = await appCtx.get(chosen.url);
    const ab = await ar.body();
    console.log('APP_HEADER_PROBE', ar.status(), ar.headers()['content-type']||'', 'LEN', ab.length, 'HEAD', ab.toString('utf8').slice(0,50).replace(/\n/g,' '));
    await appCtx.dispose();
  } catch(e) { console.log('APP_HEADER_PROBE_ERR', String(e)); }
  try {
    const chromeCtx = await require('playwright').request.newContext({
      userAgent: await page.evaluate(()=>navigator.userAgent),
      extraHTTPHeaders:{'Referer':target,'Accept':'*/*'}
    });
    const cr = await chromeCtx.get(chosen.url);
    const cb = await cr.body();
    console.log('CHROME_HEADER_PROBE', cr.status(), cr.headers()['content-type']||'', 'LEN', cb.length, 'HEAD', cb.toString('utf8').slice(0,50).replace(/\n/g,' '));
    await chromeCtx.dispose();
  } catch(e) { console.log('CHROME_HEADER_PROBE_ERR', String(e)); }

  const out=chosen.isHls?'/tmp/vg-test.mkv':'/tmp/vg-test.mp4';
  const ua=await page.evaluate(()=>navigator.userAgent);
  const args=['-hide_banner','-loglevel','warning','-user_agent',ua,'-headers','Referer: '+target+'\r\n','-i',chosen.url,'-t','10','-c','copy','-y',out];
  const ff=spawnSync('ffmpeg',args,{encoding:'utf8',timeout:120000});
  console.log('FFMPEG_EXIT',ff.status);
  console.log('FFMPEG_ERR',(ff.stderr||'').slice(-3000));
  if(ff.status!==0) throw new Error('ffmpeg failed');
  const fp=spawnSync('ffprobe',['-v','error','-show_entries','stream=codec_type,codec_name','-of','json',out],{encoding:'utf8'});
  console.log('FFPROBE',fp.stdout);
  const st=fs.statSync(out); console.log('OUTPUT_BYTES',st.size);
  if(st.size<100000) throw new Error('too small');
  console.log('VG_INTEGRATION_TEST_PASS');
  await browser.close();
}
main().catch(e=>{console.error('VG_INTEGRATION_TEST_FAIL',e&&e.stack||e);process.exit(1);});