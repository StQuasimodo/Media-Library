/** Real Electron/preload/SQLite smoke test against an isolated disposable profile. */
import { app, BrowserWindow, Menu, clipboard, dialog } from 'electron';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { join, resolve } from 'node:path';
import assert from 'node:assert/strict';
import { openLibraryDatabase } from '../electron/main/data/database';
import { LibraryRepository } from '../electron/main/data/repository';
import { LibraryService } from '../electron/main/services/library';
import { ImageCache } from '../electron/main/services/imageCache';
import { QuarkLibrary } from '../electron/main/services/quark/library';
import { installQuarkSyncFixture } from './quark-sync-fixture';
import { compositionImages, seedComposition } from './composition-fixture';

const root = process.cwd();
const output = mkdtempSync(join(root, '.harness', 'desktop-smoke-'));
const profile = join(output, 'profile');
mkdirSync(profile);
app.setPath('userData', profile);
const artworkArg = process.argv.indexOf('--artwork-dir');
const artworkDir = artworkArg >= 0 ? resolve(process.argv[artworkArg + 1]) : null;
const fixtureArtwork = process.argv.includes('--visual-fixture') ? new Map([
  ['fight-poster.jpg', 'fight.jpg'],
  ['matrix-poster.jpg', 'matrix.jpg'],
  ['fight-backdrop.jpg', 'backdrop.jpg'],
]) : null;
const delay = (ms: number) => new Promise((done) => setTimeout(done, ms));
const checks: string[] = [];
const errors: string[] = [];
const geometry: Record<string, unknown> = {};
const quarkFixture = process.argv.includes('--quark-fixture');
const quarkSyncFixture = process.argv.includes('--quark-sync-fixture');
let cloudFixture: ReturnType<typeof installQuarkSyncFixture> | null=null;

async function seed() {
  if (quarkFixture) {
    const tool = join(output, 'quark-drive.cjs');
    writeFileSync(tool, `
      const fs=require('node:fs'),p=require('node:path');
      if(process.argv[2]!=='browse')process.exit(2);
      const fid=process.argv[process.argv.indexOf('--parent-fid')+1];
      const tree={
        '0':[{fid:'media',filename:'影视',category:0}],
        media:[{fid:'show',filename:'庆余年',category:0},{fid:'film',filename:'The.Matrix.1999.1080p.mkv',category:1,size:1024}],
        show:[{fid:'episode',filename:'庆余年.第二季.第03集.mkv',category:1,size:2048}]
      };
      fs.mkdirSync('browse',{recursive:true});const file=p.resolve('browse/files.jsonl');
      fs.writeFileSync(file,(tree[fid]||[]).map(v=>JSON.stringify(v)).join('\\n'));
      console.log(JSON.stringify({code:0,type:'result',action:'browse',data:{hasMore:false,file_list:[]}}));
      console.log(JSON.stringify({code:0,type:'artifact',action:'browse',data:{file_path:file,format:'jsonl'}}));
    `);
    new QuarkLibrary(profile).setTool(tool);
  }
  const { db } = openLibraryDatabase(join(profile, 'library.db'));
  const repo = new LibraryRepository(db);
  const images = new ImageCache({ root: join(profile, 'images'), fetchImpl: (async (url: string) => {
    const name = new URL(String(url)).pathname.split('/').at(-1)!;
    const fixtureName = fixtureArtwork?.get(name);
    const file = artworkDir ? join(artworkDir, name)
      : fixtureName ? join(root, 'tests', 'fixtures', 'frontend-artwork', fixtureName) : null;
    return file && existsSync(file)
      ? new Response(readFileSync(file), { headers: { 'content-type': 'image/jpeg' } })
      : new Response('', { status: 404 });
  }) as typeof fetch });
  const library = new LibraryService({ repo, images });
  const films = [];
  for (const [index, [title, original, prefix]] of [
    ['搏击俱乐部', 'Fight Club', 'fight'],
    ['黑客帝国', 'The Matrix', 'matrix'],
  ].entries()) {
    const item = await library.importCandidate({
      source: 'tmdb', externalId: prefix === 'fight' ? '550' : '603', mediaType: 'movie', title,
      originalTitle: original, year: 1999, overview: '这是一份用于界面验收的独立收藏，不包含用户的个人数据。',
      posterUrl: `https://image.tmdb.org/${prefix}-poster.jpg`,
      backdropUrl: `https://image.tmdb.org/${prefix}-backdrop.jpg`,
      tagline: null, runtime: prefix === 'fight' ? 139 : 136,
      genres: prefix === 'fight' ? ['剧情', '悬疑'] : ['动作', '科幻'], originalLanguage: 'en', popularity: 1,
    }, { personalRating: 9, favoriteReason: '留住第一次看见这段光影时的感受。', personalReview: '在重看中，找到新的细节。', collectedAt: `2020-01-0${index + 1}T00:00:00.000Z` });
    films.push(item);
  }
  const missing = library.createManualFilm({ title: '没有剧照的收藏', year: 2001, entry: { collectedAt: '2019-01-01T00:00:00.000Z' } });
  const collection = library.createCollection({ name: '现实的另一面', description: '沿着电影里的线索，重新看见熟悉的世界。\n关于记忆、选择，以及那些值得重看的瞬间。' });
  for (const film of films) library.addFilmToCollection(collection.id, film.entry.id);
  const emptyCollection = library.createCollection({ name: '还未开始的选辑' });
  db.close();
  return { films, missing, collection, emptyCollection };
}

async function verify(win: BrowserWindow, data: Awaited<ReturnType<typeof seed>>) {
  const js = (code: string) => win.webContents.executeJavaScript(code);
  async function waitFor(code: string) {
    const deadline = Date.now() + 8000;
    while (Date.now() < deadline) {
      if (await js(code)) return;
      await delay(40);
    }
    throw new Error(`Readiness timed out: ${code}`);
  }
  async function route(path: string, ready: string) {
    await js(`(() => {
      const target=${JSON.stringify('#' + path)};
      const link=[...document.querySelectorAll('.cinema-nav a,.topbar-actions a')].find(a=>a.getAttribute('href')===target);
      if(link){link.click();return;}
      // A raw location.hash assignment copies the previous entry's state/key.
      // Use a distinct history entry for controlled deep links, just as the
      // router does, so saved filters are not accidentally reused by the test.
      history.pushState({usr:null,key:crypto.randomUUID(),idx:(history.state?.idx??0)+1},'',target);
      dispatchEvent(new PopStateEvent('popstate',{state:history.state}));
    })()`);
    await waitFor(ready);
    // Let layout, decoded artwork and CSS transitions settle before capture.
    await delay(550);
  }
  async function shot(name: string, width = 1440, height = 900) {
    win.setContentSize(width, height);
    await delay(350);
    const metrics = await js(`({
      width:innerWidth,height:innerHeight,
      topbarTop:document.querySelector('.topbar').getBoundingClientRect().top,
      pageOverflow:document.querySelector('.page').scrollWidth > document.querySelector('.page').clientWidth + 1,
      brokenImages:[...document.images].filter(i=>i.complete && !i.naturalWidth).length
    })`);
    assert.equal(metrics.pageOverflow, false, `${name}: horizontal page overflow`);
    assert.equal(metrics.brokenImages, 0, `${name}: broken images`);
    assert.equal(metrics.topbarTop, 0, `${name}: navigation moved out of view`);
    assert.equal(await js("document.querySelector('.sidebar') === null && document.querySelectorAll('nav[aria-label=\"主导航\"]').length === 1"), true, `${name}: shared cinema navigation`);
    if (await js("!!document.querySelector('.home')")) {
      assert.equal(await js("document.querySelector('.sidebar') === null"), true, 'home must use the cinema navigation');
      if (await js("document.querySelector('.page').scrollTop === 0")) {
        const actionBottom = await js("document.querySelector('.hero-actions .btn-primary').getBoundingClientRect().bottom");
        assert.ok(actionBottom <= height, `${name}: primary action below the initial viewport`);
      }
    }
    geometry[name] = metrics;
    writeFileSync(join(output, name + '.png'), (await win.webContents.capturePage()).toPNG());
    checks.push(name);
  }
  await waitFor("!!document.querySelector('.focus-rail .rail-item')");
  assert.equal(Menu.getApplicationMenu(),null,'production app must not expose native Edit/View menus');
  assert.equal(win.isMenuBarVisible(),false,'native menu bar must be hidden');
  checks.push('production native menu removed');
  assert.equal(await js('typeof window.cinema.library.home'), 'function');
  assert.equal((await js('window.cinema.app.info()')).metadataCredentialState, quarkSyncFixture ? 'configured' : 'missing');
  assert.equal(await js('window.cinema.library.stats().then(stats => stats.totalFilms)'), 3);
  checks.push('real preload IPC and SQLite');
  assert.equal(await js("document.querySelectorAll('.focus-rail .rail-item').length"), 3, 'all three recent entries are represented in the focus rail');
  if (artworkDir || fixtureArtwork) {
    await waitFor("document.querySelector('.rail-art img')?.naturalWidth > 0");
    if (artworkDir) await waitFor("[...document.querySelectorAll('.hero-layer')].some(item=>item.style.backgroundImage)");
    checks.push('cached posters loaded through mycinema protocol');
  }
  await delay(550);
  await shot('01-home');
  assert.equal(await js(`(() => {
    const nav = document.querySelector('.cinema-nav[data-glass="clear"] .glass-layers');
    return nav?.childElementCount === 4 && nav.getAttribute('aria-hidden') === 'true' &&
      getComputedStyle(nav).pointerEvents === 'none' &&
      /blur\(\d+(\.\d+)?px\)/.test(getComputedStyle(nav.querySelector('.glass-cover')).backdropFilter);
  })()`), true, 'immersive navigation samples the backdrop through four decorative layers');
  await js("document.querySelector('.rail-item').focus()");
  win.webContents.sendInputEvent({ type: 'keyDown', keyCode: 'Right' });
  win.webContents.sendInputEvent({ type: 'keyUp', keyCode: 'Right' });
  await waitFor(`document.querySelector('.hero-title')?.textContent === ${JSON.stringify(data.films[0].film.title)}`);
  if (artworkDir || fixtureArtwork) {
    await waitFor("[...document.querySelectorAll('.hero-layer')].some(item=>item.style.backgroundImage)");
    checks.push('cached landscape loaded through mycinema protocol on rail focus');
  }
  checks.push('keyboard rail changes hero');
  const railWidths = await js(`new Promise(resolve => {
    const widths=[],start=performance.now();
    const sample=()=>{widths.push(document.querySelector('.rail-item[aria-current="true"] .rail-art').offsetWidth);
      if(performance.now()-start<240)requestAnimationFrame(sample);else resolve(widths);};sample();
  })`);
  assert.equal(new Set(railWidths).size,1,'rail focus scales artwork without resizing its layout box');
  checks.push('focus rail keeps a stable layout box during animation');
  assert.equal(await js("document.querySelector('.page').scrollTop"), 0, 'rail selection must not scroll the page vertically');
  await delay(550);
  await shot('02-home-focus');
  await js("document.querySelector('.home-curation').scrollIntoView({block:'start',behavior:'instant'})");
  await waitFor("document.querySelector('.page').scrollTop > 0");
  await delay(550);
  assert.equal(await js("document.querySelector('.app-shell').dataset.scrolled"), 'true');
  await shot('11-home-curation');
  await js("document.querySelector('.page').scrollTo({top:0,behavior:'instant'})");
  await waitFor("document.querySelector('.page').scrollTop === 0");
  for (const [width, height] of [[1024,680],[1280,800],[1920,1080]]) await shot(`home-${width}`, width, height);
  win.setContentSize(1440,900);
  await js("document.querySelector('.page').scrollTo({top:document.querySelector('.page').scrollHeight,behavior:'instant'})");
  await waitFor("document.querySelector('.page').scrollTop > 0");
  const motionSamples=await js(`new Promise(resolve=>{
    const samples=[],start=performance.now();document.documentElement.dataset.motion='full';location.hash='#/library';
    const frame=()=>{const page=document.querySelector('.page-inner'),cursor=document.querySelector('.cinema-nav-cursor');
      samples.push({x:cursor.getBoundingClientRect().x,width:cursor.offsetWidth,opacity:Number(getComputedStyle(page).opacity)});
      if(performance.now()-start<600)requestAnimationFrame(frame);else resolve(samples);};requestAnimationFrame(frame);
  })`);
  assert.ok(motionSamples.some((s:any)=>s.opacity>.01&&s.opacity<.99),'library entry has intermediate opacity');
  const navStart=motionSamples[0].x,navEnd=motionSamples.at(-1).x;
  assert.ok(Math.abs(navEnd-navStart)>20&&motionSamples.some((s:any)=>s.x>Math.min(navStart,navEnd)+2&&s.x<Math.max(navStart,navEnd)-2),'persistent top navigation moves through intermediate positions');
  assert.ok(new Set(motionSamples.map((s:any)=>s.width)).size<=2,'navigation changes layout width only at its destinations');
  await waitFor("!!document.querySelector('.poster-grid')");
  checks.push('actual rendered library entry and persistent top navigation have intermediate animation frames');
  const posterHitbox = await js(`(()=>{const r=document.querySelector('.poster-card').getBoundingClientRect();return{x:r.x,y:r.y,bottom:r.bottom,width:r.width}})()`);
  win.webContents.sendInputEvent({type:'mouseMove',x:Math.round(posterHitbox.x+posterHitbox.width/2),y:Math.floor(posterHitbox.bottom-1)});
  await delay(260);
  assert.ok(Math.abs(await js("document.querySelector('.poster-card').getBoundingClientRect().y")-posterHitbox.y)<.1,'poster hover keeps its pointer target stationary');
  win.webContents.sendInputEvent({type:'mouseMove',x:5,y:5});
  checks.push('poster edge hover has a stable hit target');
  assert.equal(await js("document.querySelector('.page').scrollTop"), 0);
  checks.push('route change resets page scroll');
  await shot('03-library');
  const segmentCentering = `(() => {
    const control = document.querySelector('.library-view-switch');
    const row = control.getBoundingClientRect();
    return [...control.querySelectorAll('button')].map(button => {
      const bounds = button.getBoundingClientRect();
      const label = button.querySelector('span').getBoundingClientRect();
      return { width: bounds.width, y: label.top + label.height / 2 - row.top - row.height / 2,
        x: label.left + label.width / 2 - bounds.left - bounds.width / 2 };
    });
  })()`;
  for (const [width, height] of [[1440, 900], [1024, 680]]) {
    win.setContentSize(width, height);
    await waitFor(`innerWidth === ${width}`);
    const segments = await js(segmentCentering);
    assert.equal(segments.length,3);
    for (const label of segments) {
      assert.ok(Math.abs(segments[0].width - label.width) < 1);
      assert.ok(Math.abs(label.x) < 1 && Math.abs(label.y) < 1, JSON.stringify(label));
    }
  }
  win.setContentSize(1440, 900);
  await waitFor('innerWidth === 1440');
  const viewMotion=await js(`new Promise(resolve => {
    const control=document.querySelector('.library-view-switch'),cursor=control.querySelector('.library-view-indicator');
    const [,wall,folders]=control.querySelectorAll('button'),start=performance.now();
    const from=cursor.getBoundingClientRect().x,to=folders.getBoundingClientRect().x;
    const frames=[];
    folders.click();setTimeout(()=>wall.click(),80);setTimeout(()=>folders.click(),150);
    function frame(now) {
      const grid=document.querySelector('.poster-grid,.series-folder-grid');
      frames.push({x:cursor.getBoundingClientRect().x,opacity:Number(getComputedStyle(grid).opacity)});
      if(now-start<620)requestAnimationFrame(frame);else resolve({frames,from,to,mode:control.dataset.view});
    }
    requestAnimationFrame(frame);
  })`);
  assert.equal(viewMotion.mode,'folders');
  assert.ok(Math.abs(viewMotion.frames.at(-1).x-viewMotion.to)<1);
  assert.ok(viewMotion.frames.some((frame:any)=>frame.x>viewMotion.from+2&&frame.x<viewMotion.to-2),'view indicator has intermediate positions');
  assert.ok(viewMotion.frames.every((frame:any)=>frame.opacity>=.89),'view switch keeps the grid visible');
  await shot('24-library-view-folders');
  await js("document.documentElement.dataset.motion='reduce';document.querySelector('.library-view-switch [aria-pressed=false]').click()");
  await waitFor("!!document.querySelector('.poster-grid')");
  assert.equal(await js("getComputedStyle(document.querySelector('.poster-grid')).opacity"),'1');
  await js("document.documentElement.dataset.motion='full'");
  checks.push('equal and centered library segments at two widths, interrupted animation, and reduced motion');
  if (artworkDir || fixtureArtwork) {
    const fightCard = "[...document.querySelectorAll('.poster-card')].find(poster=>poster.title==='搏击俱乐部')";
    await waitFor(`!!(${fightCard})?.querySelector('img.is-loaded')`);
    await js(`(${fightCard}).focus({preventScroll:true})`);
    await waitFor("!!document.querySelector('.library-atmosphere .hero-layer[style]')");
    assert.match(await js(`getComputedStyle((${fightCard}), '::before').backgroundImage`), /mycinema:\/\/image\/poster\//);
    await shot('23-library-cached-artwork-focus');
    checks.push('focused poster reuses cached artwork for its color halo and landscape background');
    const fade=await js(`new Promise(resolve=>{
      [...document.querySelectorAll('.poster-card')].find(card=>card.title==='没有剧照的收藏').focus({preventScroll:true});
      const started=performance.now(),states=[];
      function frame(now){
        const photo=document.querySelector('.library-atmosphere .hero-layer[style]');
        states.push(photo ? Number(getComputedStyle(photo).opacity) : null);
        if(now-started<700)requestAnimationFrame(frame);else resolve(states);
      }
      requestAnimationFrame(frame);
    })`);
    assert.ok(fade.some((opacity:number|null)=>opacity!==null&&opacity>.01&&opacity<.99),'a missing landscape fades the outgoing artwork before removing it');
    assert.equal(fade.at(-1),null);
    checks.push('missing library landscape removes the previous artwork through intermediate frames');
  }
  assert.equal(await js("!document.querySelector('.poster-card .glass-layers')"), true, 'poster artwork stays free of glass layers');
  checks.push('decorative navigation material samples the background and leaves poster artwork clean');
  const densityToggle = "document.querySelector('[aria-label=高密度海报]')";
  await js(`${densityToggle}.click()`);
  await waitFor(`${densityToggle}.getAttribute('aria-pressed') === 'true'`);
  assert.equal(await js("window.cinema.settings.get().then(state=>state.settings.posterDensity)"), 'compact');
  assert.equal(await js("getComputedStyle(document.querySelector('.poster-caption')).display"), 'none');
  assert.equal(await js("!!document.querySelector('.poster-card').getAttribute('aria-label')"), true);
  await shot('21-library-dense');
  await js(`${densityToggle}.click()`);
  await waitFor(`${densityToggle}.getAttribute('aria-pressed') === 'false'`);
  assert.equal(await js("window.cinema.settings.get().then(state=>state.settings.posterDensity)"), 'comfortable');
  checks.push('high-density poster view persists through real settings IPC and preserves accessible titles');
  await js(`(() => {
    const poster = document.querySelector('.poster-card');
    poster.focus();
    poster.dispatchEvent(new KeyboardEvent('keydown',{key:'F10',shiftKey:true,bubbles:true}));
  })()`);
  await waitFor("document.activeElement?.matches('.poster-context [role=menuitem]')");
  await shot('22-poster-context');
  win.webContents.sendInputEvent({type:'keyDown',keyCode:'Escape'});
  win.webContents.sendInputEvent({type:'keyUp',keyCode:'Escape'});
  await waitFor("!document.querySelector('.poster-context') && document.activeElement.matches('.poster-card')");
  checks.push('keyboard poster menu opens and Escape restores poster focus');
  await js(`(() => {
    const search = document.querySelector('[aria-label="打开全局搜索"]');
    search.focus();
    search.click();
  })()`);
  await waitFor("document.activeElement?.matches('.palette-input')");
  win.webContents.sendInputEvent({type:'keyDown',keyCode:'Tab'});
  win.webContents.sendInputEvent({type:'keyUp',keyCode:'Tab'});
  await waitFor("document.activeElement === document.querySelectorAll('.palette-item')[0]");
  win.webContents.sendInputEvent({type:'keyDown',keyCode:'Down'});
  win.webContents.sendInputEvent({type:'keyUp',keyCode:'Down'});
  await waitFor("document.activeElement === document.querySelectorAll('.palette-item')[1] && document.activeElement.dataset.active === 'true'");
  win.webContents.sendInputEvent({type:'keyDown',keyCode:'Escape'});
  win.webContents.sendInputEvent({type:'keyUp',keyCode:'Escape'});
  await waitFor("!document.querySelector('.palette') && document.activeElement.matches('[aria-label=打开全局搜索]')");
  checks.push('global search moves keyboard focus between actions and restores its trigger on Escape');
  await js("document.querySelector('[aria-controls=library-filters]').click()");
  await waitFor("!!document.querySelector('[aria-label=按观看状态筛选]')");
  const picker=await js(`(() => {
    const select=document.querySelector('[aria-label="按观看状态筛选"]');
    const rect=select.getBoundingClientRect();
    return {x:Math.round(rect.x+rect.width/2),y:Math.round(rect.y+rect.height/2),
      appearance:getComputedStyle(select).appearance,
      background:getComputedStyle(select,'::picker(select)').backgroundColor,
      color:getComputedStyle(select,'::picker(select)').color};
  })()`);
  assert.equal(picker.appearance,'base-select');
  assert.equal(picker.background,'rgb(27, 32, 41)');assert.equal(picker.color,'rgb(233, 236, 242)');
  win.webContents.sendInputEvent({type:'mouseDown',x:picker.x,y:picker.y,button:'left',clickCount:1});
  win.webContents.sendInputEvent({type:'mouseUp',x:picker.x,y:picker.y,button:'left',clickCount:1});
  await waitFor("document.querySelector('[aria-label=按观看状态筛选]')?.matches(':open') === true");
  await shot('20-library-filter-menu');
  win.webContents.sendInputEvent({type:'keyDown',keyCode:'Escape'});
  win.webContents.sendInputEvent({type:'keyUp',keyCode:'Escape'});
  await waitFor("document.querySelector('[aria-label=按观看状态筛选]')?.matches(':open') === false");
  checks.push('real expanded library select uses dark themed picker and readable text; mouse opens and Escape dismisses');
  await js(`(() => {
    const input = document.querySelector('[aria-label="搜索影视库"]');
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(input, 'Matrix');
    input.dispatchEvent(new Event('input', { bubbles: true }));
  })()`);
  await waitFor("document.querySelector('.result-count')?.textContent === '1 部' && document.querySelector('.poster-title')?.textContent === '黑客帝国'");
  await js("document.querySelector('.active-filters button').click()");
  await waitFor("document.querySelector('.result-count')?.textContent === '3 部'");
  await js("if(!document.querySelector('.library-filter-panel'))document.querySelector('[aria-controls=library-filters]').click()");
  await js(`(() => {
    const select = document.querySelector('[aria-label="按年份筛选"]');
    select.value = '2001'; select.dispatchEvent(new Event('change', { bubbles: true }));
  })()`);
  await waitFor("document.querySelector('.result-count')?.textContent === '1 部' && document.querySelector('.poster-title')?.textContent === '没有剧照的收藏'");
  await js("document.querySelector('.active-filters button').click()");
  await waitFor("document.querySelector('.result-count')?.textContent === '3 部'");
  checks.push('library search, year filter and clear through real UI');
  if(process.platform==='win32') {
    const previousClipboard=await clipboard.readText();
    try {
      await js(`(() => {const input=document.querySelector('[aria-label="搜索影视库"]');
        Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set.call(input,'Matrix');
        input.dispatchEvent(new Event('input',{bubbles:true}));input.focus();})()`);
      win.webContents.focus();
      for(const key of ['A','C']) {
        win.webContents.sendInputEvent({type:'keyDown',keyCode:key,modifiers:['control']});
        win.webContents.sendInputEvent({type:'keyUp',keyCode:key,modifiers:['control']});
      }
      await delay(120);
      assert.equal((await clipboard.readText())==='Matrix',true,'standard text copy must work without visible native menus');
      checks.push('Windows clipboard shortcuts work with no native menu');
      await js("document.querySelector('.active-filters button').click()");
      await waitFor("document.querySelector('.result-count')?.textContent === '3 部'");
    } finally {await clipboard.writeText(previousClipboard);}
  }
  await shot('library-1024', 1024, 680);
  win.setContentSize(1440, 900);
  await route(`/film/${data.films[0].film.id}`, "!!document.querySelector('.film-title')");
  assert.equal(await js("document.querySelector('.personal-section .film-section-head')?.textContent.includes('我的记录')"), true);
  await shot('04-film');
  const detailOpening=await js(`({hero:document.querySelector('.film-stage').getBoundingClientRect().height,title:document.querySelector('.film-title').getBoundingClientRect().top,height:innerHeight,scroll:document.querySelector('.page').scrollTop})`);
  assert.ok(detailOpening.hero>=detailOpening.height*.65&&detailOpening.hero<detailOpening.height*.85&&detailOpening.title>detailOpening.height*.29&&detailOpening.scroll===0,'detail preserves most of first viewport for artwork');
  const previousMotion = await js("document.documentElement.dataset.motion");
  await js("document.documentElement.dataset.motion='full';document.querySelector('.page').scrollTo({top:320,behavior:'instant'})");
  await waitFor("parseFloat(getComputedStyle(document.querySelector('.film-copy')).getPropertyValue('--detail-title-shift')) > 0");
  const detailScroll=await js(`({progress:Number(getComputedStyle(document.querySelector('.film-stage .hero-layers')).getPropertyValue('--detail-focus')),title:document.querySelector('.film-copy').getBoundingClientRect().top,shift:getComputedStyle(document.querySelector('.film-copy')).getPropertyValue('--detail-title-shift'),blur:getComputedStyle(document.querySelector('.film-stage .hero-layer'),'::after').filter})`);
  assert.ok(detailScroll.progress>.3&&parseFloat(detailScroll.shift)>0&&detailScroll.blur==='blur(12px)', `scroll blends an actual blurred layer and offsets title: ${JSON.stringify(detailScroll)}`);
  await shot('30-detail-scroll');
  await js("document.documentElement.dataset.motion='reduce';document.querySelector('.page').scrollTo({top:360,behavior:'instant'})");await delay(80);
  assert.equal(await js("getComputedStyle(document.querySelector('.film-copy')).getPropertyValue('--detail-title-shift')"),'0px');
  assert.equal(await js("getComputedStyle(document.querySelector('.film-stage .hero-layers')).getPropertyValue('--detail-art-shift')"),'0px');
  await js(`document.documentElement.dataset.motion=${JSON.stringify(previousMotion ?? 'system')};document.querySelector('.page').scrollTo({top:0,behavior:'instant'})`);await delay(80);
  checks.push('large detail hero, progressive blur/title scroll and explicit reduced-motion preference verified in actual renderer');
  await js("document.querySelector('.film-tools summary').click()");
  await waitFor("document.querySelector('.film-tools').open");
  await js("[...document.querySelectorAll('.film-tools button')].find(b=>b.textContent.includes('编辑资料')).click()");
  await waitFor("!!document.querySelector('.modal')");
  await js("[...document.querySelectorAll('.modal button')].find(b=>b.textContent.trim()==='取消').click()");
  await waitFor("!document.querySelector('.modal')");
  await js("document.querySelector('.film-tools').open = false; document.querySelector('.cinema-primary').click()");
  await waitFor("document.querySelector('.page').scrollTop > 0");
  await delay(550);
  const resourceTop = await js("document.querySelector('#resources').getBoundingClientRect().top");
  assert.ok(resourceTop >= 88 && resourceTop < 900, 'resource shortcut must leave the heading visible below navigation');
  checks.push('film more-actions edit dialog and resource navigation');
  await js("document.querySelector('.page').scrollTo({top:0,behavior:'instant'})");
  await shot('film-1024', 1024, 680);
  win.setContentSize(1440, 900);
  await route('/collections', "!!document.querySelector('.collection-grid')");
  await shot('05-collections');
  await js("[...document.querySelectorAll('button')].find(b=>b.textContent.includes('新建专题')).focus();document.activeElement.click()");
  await waitFor("!!document.querySelector('#collection-desc')");
  await js("document.querySelector('#collection-desc').focus()");
  for(const text of ['连','续','输入']) {await win.webContents.insertText(text);await delay(40);}
  assert.equal(await js("document.activeElement.id==='collection-desc' && document.querySelector('#collection-desc').value==='连续输入'"),true,'editing a controlled field must not reset focus on rerender');
  await js("[...document.querySelectorAll('.modal button')].find(b=>b.textContent.trim()==='创建').click()");
  await waitFor("document.querySelector('#collection-name')?.getAttribute('aria-invalid')==='true'");
  assert.equal(await js("document.activeElement.id"),'collection-name');
  win.webContents.sendInputEvent({type:'keyDown',keyCode:'Escape'});
  win.webContents.sendInputEvent({type:'keyUp',keyCode:'Escape'});
  await waitFor("!document.querySelector('.modal')");
  assert.equal(await js("document.activeElement.textContent.includes('新建专题')"),true,'modal close must restore its trigger');
  checks.push('native text input, associated validation and modal return focus');
  await js("document.querySelector('.collection-actions button').click()");
  await waitFor("!!document.querySelector('.modal')");
  assert.equal(await js("location.hash"), '#/collections', 'edition edit must not follow the cover link');
  await js("[...document.querySelectorAll('.modal button')].find(b=>b.textContent.trim()==='取消').click()");
  await waitFor("!document.querySelector('.modal')");
  checks.push('edition edit controls do not navigate');
  await route(`/collections/${data.collection.id}`, "!!document.querySelector('.collection-stage-title')");
  assert.equal(await js("document.querySelectorAll('.collection-film').length"), 2);
  await shot('06-collection');
  await js("document.querySelector('.collection-stage .btn').click()");
  await waitFor("!!document.querySelector('.modal .row-card')");
  await js("document.querySelector('.modal .row-card button').click()");
  await waitFor("document.querySelectorAll('.collection-film').length === 3");
  await js("[...document.querySelectorAll('.modal button')].find(b=>b.textContent.trim()==='完成').click()");
  await js(`document.querySelector('[aria-label="从专题中移除 ${data.missing.film.title}"]').click()`);
  await waitFor("document.querySelectorAll('.collection-film').length === 2");
  assert.equal(await js(`window.cinema.collections.detail(${JSON.stringify(data.collection.id)}).then(d=>d.entries.length)`), 2);
  checks.push('collection add/remove through real UI and IPC');
  await route(`/collections/${data.emptyCollection.id}`, `document.querySelector('.collection-stage-title')?.textContent === ${JSON.stringify(data.emptyCollection.name)}`);
  assert.equal(await js("document.querySelectorAll('.collection-film').length"), 0);
  await shot('08-collection-empty');
  await route(`/film/${data.missing.film.id}`, `document.querySelector('.film-title')?.textContent === ${JSON.stringify(data.missing.film.title)}`);
  await shot('07-film-no-art');
  await route('/watchlist', "document.querySelectorAll('.watchlist-list .row-card').length === 3");
  await shot('12-watchlist');
  await shot('watchlist-1024', 1024, 680);
  win.setContentSize(1440, 900);
  const markedEntry = await js("document.querySelector('.watchlist-list .row-title').textContent");
  await js("document.querySelector('.watchlist-list .row-actions button').click()");
  await waitFor("document.querySelectorAll('.watchlist-list .row-card').length === 2");
  assert.equal(await js(`window.cinema.library.list({watchStatus:'watching'}).then(items=>items.some(e=>e.film.title===${JSON.stringify(markedEntry)}))`), true);
  await waitFor("!!document.activeElement?.dataset.browseKey?.startsWith('watch:')");
  checks.push('watchlist status update persists through real IPC and keeps keyboard focus');
  await route('/settings', "!!document.querySelector('.settings-layout')");
  await shot('13-settings');
  await route('/settings#quark', "!!document.querySelector('#quark')");
  assert.equal(await js("location.hash.startsWith('#/settings')"), true);
  assert.equal(await js("document.querySelector('.page').scrollTop > 0"), true, 'settings anchor must survive page scroll reset');
  assert.equal(await js("[...document.querySelectorAll('#quark button')].some(b=>b.textContent==='关联夸克账号')"), true);
  assert.equal((await js("window.cinema.quarkWeb.status()")).state, 'not_checked', 'fresh isolated profile must not claim a verified account');
  await shot('14-quark-connection');
  if (process.argv.includes('--quark-web-probe')) {
    const connected = await js("window.cinema.quarkWeb.check()");
    assert.equal(connected.state, 'login_required', 'empty integrated session must require login');
    await js("window.cinema.quarkWeb.connect()");
    const remote = BrowserWindow.getAllWindows().find(window => window !== win);
    assert.ok(remote, 'integrated official login window created');
    assert.equal(await remote.webContents.executeJavaScript("typeof window.cinema"), 'undefined');
    assert.equal(await remote.webContents.executeJavaScript("typeof require"), 'undefined');
    remote.close();
    assert.equal((await js("window.cinema.quarkWeb.disconnect()")).state, 'login_required');
    checks.push('integrated web login IPC, real anonymous endpoint and remote isolation');
  }
  if (quarkFixture) {
    await js("document.querySelector('#quark details').open = true");
    await waitFor("[...document.querySelectorAll('#quark button')].some(b=>b.textContent==='选择云端文件夹' && !b.disabled)");
    await js("[...document.querySelectorAll('#quark button')].find(b=>b.textContent==='选择云端文件夹').click()");
    await waitFor("!!document.querySelector('.quark-folders button:not(:disabled)')");
    await js("[...document.querySelectorAll('.quark-folders button')].find(b=>b.textContent.trim()==='影视').click()");
    await waitFor("document.querySelector('.quark-breadcrumbs')?.textContent.includes('影视') && !!document.querySelector('.modal-footer button:not(:disabled)')");
    await js("[...document.querySelectorAll('.modal-footer button')].find(b=>b.textContent==='读取此文件夹').click()");
    await waitFor("document.querySelectorAll('.quark-video').length === 2");
    assert.equal(await js("window.cinema.quark.status().then(s=>s.inventory.videos.length)"), 2);
    assert.equal(await js("window.cinema.library.stats().then(s=>s.totalFilms)"), 3);
    checks.push('Quark read-only folder UI/IPC with fixture CLI (not live account)');
  }
  await js("document.querySelector('#quark').scrollIntoView({block:'start',behavior:'instant'})");
  await shot('09-quark-folder');
  const extraFilmIds: string[]=[];
  if (quarkSyncFixture) {
    assert.ok(cloudFixture);
    await js("[...document.querySelectorAll('#quark button')].find(b=>b.textContent==='检查连接').click()");
    await waitFor("[...document.querySelectorAll('#quark button')].some(b=>b.textContent==='浏览云端目录' && !b.disabled)");
    await js("[...document.querySelectorAll('#quark button')].find(b=>b.textContent==='浏览云端目录').click()");
    await waitFor("[...document.querySelectorAll('#quark button')].some(b=>b.textContent==='文件夹 · 验证影视')");
    await js("[...document.querySelectorAll('#quark button')].find(b=>b.textContent==='文件夹 · 验证影视').click()");
    await waitFor("[...document.querySelectorAll('#quark button')].some(b=>b.textContent==='使用当前目录并开始匹配' && !b.disabled)");
    const autoImportInput = "document.querySelectorAll('.quark-sync-options input[type=checkbox]')[1]";
    assert.equal(await js(`${autoImportInput}.checked`),true,'new sources default to automatic admission');
    assert.equal(await js("document.querySelector('[aria-label=匹配模式]').value"),'smart');
    await js(`${autoImportInput}.click()`);
    await js("[...document.querySelectorAll('#quark button')].find(b=>b.textContent==='使用当前目录并开始匹配').click()");
    await waitFor("document.querySelectorAll('.quark-match-group[data-match-state=review]').length===2");
    let sync=await js('window.cinema.quarkSync.status()');
    assert.equal(sync.videos,3);assert.equal(sync.groups.length,2);
    await js("document.querySelector('.quark-sync-panel').scrollIntoView({block:'start',behavior:'instant'})");
    await shot('15-quark-matches');
    await js("[...document.querySelectorAll('#quark button')].find(b=>b.textContent==='确认 2 组高置信匹配').click()");
    await waitFor("[...document.querySelectorAll('#quark [role=status]')].some(node=>node.textContent.includes('2 组已关联'))");
    sync=await js('window.cinema.quarkSync.status()');
    const tv=sync.groups.find((group: any)=>group.query.mediaType==='tv').film;
    const movieGroup=sync.groups.find((group: any)=>group.query.mediaType==='all').film;
    assert.notEqual(tv.id,movieGroup.id,'same TMDB numeric id in movie/tv namespaces must remain distinct');
    assert.equal(movieGroup.id,data.films[1].film.id,'existing movie must be reused');
    extraFilmIds.push(tv.id);
    let tvDetail=await js(`window.cinema.library.detail(${JSON.stringify(tv.id)})`);
    assert.equal(tvDetail.cloudResources.length,2);
    assert.ok(tvDetail.film.posterPath,'cloud matching caches imported artwork');
    const movieDetail=await js(`window.cinema.library.detail(${JSON.stringify(movieGroup.id)})`);
    assert.equal(movieDetail.entry.personalRating,9);
    assert.equal(movieDetail.cloudResources[0].size,2_000_000_000);
    assert.equal(movieDetail.cloudResources[0].technical.resolution,'2160p');
    assert.equal(movieDetail.cloudResources[0].technical.videoCodec,'H.265 / HEVC');
    assert.deepEqual(movieDetail.cloudResources[0].technical.audioCodecs,['TrueHD','Atmos']);
    assert.equal(tvDetail.cloudResources[0].technical.encoder,'x265');
    assert.equal(tvDetail.cloudResources[0].technical.bitDepth,10);
    const searches=cloudFixture.searches();
    cloudFixture.incremental();
    await js('window.cinema.quarkSync.scan()');
    await waitFor("window.cinema.quarkSync.status().then(s=>!s.busy)");
    tvDetail=await js(`window.cinema.library.detail(${JSON.stringify(tv.id)})`);
    assert.equal(tvDetail.cloudResources.length,3);assert.equal(cloudFixture.searches(),searches,'incremental episodes reuse a confirmed match');
    cloudFixture.removeSecond();await js('window.cinema.quarkSync.scan()');
    await waitFor("window.cinema.quarkSync.status().then(s=>!s.busy)");
    tvDetail=await js(`window.cinema.library.detail(${JSON.stringify(tv.id)})`);
    assert.equal(tvDetail.cloudResources.find((file:any)=>file.fileId==='sync-e2').present,false);
    const completed=(await js('window.cinema.quarkSync.status()')).source.lastScanAt;
    cloudFixture.setFailure(true);await js('window.cinema.quarkSync.scan()');
    await waitFor("window.cinema.quarkSync.status().then(s=>!s.busy)");
    assert.equal((await js('window.cinema.quarkSync.status()')).source.lastScanAt,completed,'failed recursive read must not replace a complete inventory');
    cloudFixture.setFailure(false);
    await route(`/film/${tv.id}`,"document.querySelectorAll('.cloud-resource').length===3");
    await js("document.querySelector('#resources').scrollIntoView({block:'start',behavior:'instant'})");
    assert.equal(await js("document.querySelector('.cloud-resources').textContent.includes('H.265 / HEVC')"),true);
    await shot('16-quark-cloud-resources');
    await route('/settings',"!!document.querySelector('#quark')");
    await waitFor(`!!${autoImportInput}`);
    await js(`${autoImportInput}.click();`);
    await js("[...document.querySelectorAll('#quark button')].find(b=>b.textContent==='保存同步选项').click()");
    await waitFor("window.cinema.quarkSync.status().then(s=>s.source.autoImport)");
    cloudFixture.addSeasons();
    await js("[...document.querySelectorAll('#quark button')].find(b=>b.textContent==='读取增量并匹配').click()");
    await waitFor("window.cinema.quarkSync.status().then(s=>!s.busy && s.groups.some(g=>g.season===2 && g.film))");
    await waitFor("document.querySelector('.quark-sync-panel > details')?.textContent.includes('暗黑 · 第2季')");
    await js("document.querySelector('.quark-sync-panel > details').open=true");
    await js("[...document.querySelectorAll('.quark-sync-panel > details button')].find(b=>b.parentElement.textContent.includes('暗黑 · 第2季')).click()");
    await waitFor("window.cinema.quarkSync.status().then(s=>s.groups.some(g=>g.season===2 && !g.film))");
    await waitFor("[...document.querySelectorAll('.quark-match-group')].some(g=>g.textContent.includes('第 2 季') && [...g.querySelectorAll('button')].some(b=>b.textContent==='重新匹配'&&!b.disabled))");
    await js("[...document.querySelectorAll('.quark-match-group')].filter(g=>g.textContent.includes('第 2 季')).flatMap(g=>[...g.querySelectorAll('button')]).find(b=>b.textContent==='重新匹配').click()");
    await waitFor("window.cinema.quarkSync.status().then(s=>s.groups.some(g=>g.season===2 && g.film))");
    checks.push('smart mode automatically admits a new season and UI history supports scoped undo and rematch');
    await waitFor("[...document.querySelectorAll('#quark button')].some(b=>b.textContent==='手动创建第3季并关联' && !b.disabled)");
    await js("[...document.querySelectorAll('#quark button')].find(b=>b.textContent==='手动创建第3季并关联').click()");
    await waitFor("window.cinema.quarkSync.status().then(s=>s.groups.some(g=>g.season===3 && g.film))");
    const seasons=await js('window.cinema.quarkSync.status()');
    const second=seasons.groups.find((g:any)=>g.season===2).film;
    const obscure=seasons.groups.find((g:any)=>g.season===3).film;
    extraFilmIds.push(second.id,obscure.id);
    const secondDetail=await js(`window.cinema.library.detail(${JSON.stringify(second.id)})`);
    assert.notEqual(second.id,tv.id);assert.equal(secondDetail.film.externalId,'603:season:2');
    assert.equal(secondDetail.film.year,2019);assert.equal(secondDetail.cloudResources.length,1);
    assert.equal((await js(`window.cinema.library.detail(${JSON.stringify(obscure.id)})`)).film.metadataSource,'manual');
    const refreshed=await js(`window.cinema.metadata.refresh(${JSON.stringify(second.id)})`);
    assert.equal(refreshed.externalId,'603:season:2');assert.equal(refreshed.year,2019);
    const firstDetail=await js(`window.cinema.library.detail(${JSON.stringify(tv.id)})`);
    assert.ok(refreshed.backdropPath);assert.notEqual(refreshed.backdropPath,firstDetail.film.backdropPath);
    for(const [filmId,backdropPath,name] of [[tv.id,firstDetail.film.backdropPath,'21-season1-backdrop'],[second.id,refreshed.backdropPath,'22-season2-backdrop']]) {
      await route(`/film/${filmId}`,"!!document.querySelector('.film-title')");
      await waitFor(`document.querySelector('.hero-layer:last-child')?.style.backgroundImage.includes(${JSON.stringify(backdropPath)})`);
      await shot(name);
    }
    checks.push('season-specific promotional gallery images cached and displayed through real import/refresh/UI');
    checks.push('independent TV seasons, real season endpoint import/refresh and missing-title manual creation through UI/IPC');
    checks.push('controlled Quark/TMDB: select folder through UI, recurse, match, confirm, real import/cache/SQLite, typed IDs, increment, missing files, failed scan and session isolation (not live account)');
    async function openTvSeasons() {
      await js("document.querySelector('[aria-label=添加影视作品]').click()");
      await waitFor("!!document.querySelector('#import-query')");
      await js("(()=>{const input=document.querySelector('#import-query');Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set.call(input,'绝命毒师');input.dispatchEvent(new Event('input',{bubbles:true}));})()");
      await js("[...document.querySelectorAll('.modal button')].find(b=>b.textContent.trim()==='搜索').click()");
      await waitFor("[...document.querySelectorAll('.import-item button')].some(b=>b.textContent==='选择季')");
      await js("[...document.querySelectorAll('.import-item button')].find(b=>b.textContent==='选择季').click()");
      await waitFor("document.querySelectorAll('[data-season-number]').length===6");
    }
    await openTvSeasons();await shot('17-tmdb-season-picker');
    await js("document.querySelector('[data-season-number=\"1\"] button').click()");
    await waitFor("document.querySelector('.modal-title')?.textContent==='确认导入影视资料'");
    await js("[...document.querySelectorAll('.modal-footer button')].find(b=>b.textContent.includes('确认导入')).click()");
    await waitFor("!document.querySelector('.modal')");
    const firstSeason=(await js("window.cinema.library.list({search:'绝命毒师'})")).find((entry:any)=>entry.film.externalId==='1396:season:1');
    assert.ok(firstSeason);extraFilmIds.push(firstSeason.filmId);
    await js(`window.cinema.library.updateEntry(${JSON.stringify(firstSeason.id)},{personalRating:8.5})`);
    await openTvSeasons();
    assert.equal(await js("document.querySelector('[data-season-number=\"1\"] input').disabled"),true);
    await js("document.querySelector('[data-season-number=\"2\"] input').click();document.querySelector('[data-season-number=\"3\"] input').click()");
    await js("[...document.querySelectorAll('.season-picker button')].find(b=>b.textContent==='导入所选 2 季').click()");
    await waitFor("document.querySelector('[data-season-number=\"2\"] input').disabled && document.querySelector('[data-season-number=\"3\"] input').disabled");
    await waitFor("[...document.querySelectorAll('.season-picker button')].some(b=>b.textContent==='收藏整剧' && !b.disabled)");
    await shot('18-tmdb-seasons-collected');
    const imported=await js("window.cinema.library.list({search:'绝命毒师'})");
    assert.equal(imported.length,3);assert.equal(imported.find((entry:any)=>entry.id===firstSeason.id).personalRating,8.5);
    for(const entry of imported)if(entry.id!==firstSeason.id)extraFilmIds.push(entry.filmId);
    assert.equal(imported.find((entry:any)=>entry.film.externalId==='1396:season:2').film.overview,null);

    cloudFixture.setSeasonFailure(5);
    await js("document.querySelector('[data-season-number=\"4\"] input').click();document.querySelector('[data-season-number=\"5\"] input').click()");
    await js("[...document.querySelectorAll('.season-picker button')].find(b=>b.textContent==='导入所选 2 季').click()");
    await waitFor("document.querySelector('.season-picker [role=alert]')?.textContent.includes('已保存 1 季')");
    assert.equal(await js("document.querySelector('[data-season-number=\"4\"] input').disabled"),true);
    assert.equal(await js("document.querySelector('[data-season-number=\"5\"] input').disabled"),false);
    cloudFixture.setSeasonFailure(null);
    await waitFor("[...document.querySelectorAll('.season-picker button')].some(b=>b.textContent==='导入所选 1 季' && !b.disabled)");
    await js("[...document.querySelectorAll('.season-picker button')].find(b=>b.textContent==='导入所选 1 季').click()");
    await waitFor("document.querySelector('[data-season-number=\"5\"] input').disabled");
    await waitFor("[...document.querySelectorAll('.season-picker button')].some(b=>b.textContent==='收藏整剧' && !b.disabled)");
    for (const entry of await js("window.cinema.library.list({search:'绝命毒师'})"))
      if(!extraFilmIds.includes(entry.filmId))extraFilmIds.push(entry.filmId);
    checks.push('season batch partial failure preserves completed imports and retries only the remaining season');
    await js("[...document.querySelectorAll('.season-picker button')].find(b=>b.textContent==='收藏整剧').click()");
    await waitFor("document.querySelector('.modal-title')?.textContent==='确认导入影视资料'");
    await js("[...document.querySelectorAll('.modal-footer button')].find(b=>b.textContent.includes('确认导入')).click()");
    await waitFor("!document.querySelector('.modal')");
    const whole=(await js("window.cinema.library.list({search:'绝命毒师'})")).find((entry:any)=>entry.film.externalId==='1396');
    assert.ok(whole);extraFilmIds.push(whole.filmId);
    await openTvSeasons();
    await js("document.querySelector('.season-picker details summary').click()");
    await js("(()=>{const input=document.querySelector('[aria-label=手动补录季数]');Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set.call(input,'6');input.dispatchEvent(new Event('input',{bubbles:true}));})()");
    await js("[...document.querySelectorAll('.season-picker button')].find(b=>b.textContent==='填写本季资料').click()");
    await waitFor("document.querySelector('#manual-title')?.value==='绝命毒师 · 第6季'");
    await js("[...document.querySelectorAll('.modal-footer button')].find(b=>b.textContent.includes('添加到收藏库')).click()");
    await waitFor("!document.querySelector('.modal')");
    const manualSeason=(await js("window.cinema.library.list({search:'绝命毒师'})")).find((entry:any)=>entry.film.metadataSource==='manual');
    assert.ok(manualSeason);extraFilmIds.push(manualSeason.filmId);
    checks.push('normal TMDB search expands six season rows, single/batch season import, collected markers, personal rating preservation, whole-series choice and manual missing-season form through real UI/IPC');
    const noStill=imported.find((entry:any)=>entry.film.externalId==='1396:season:3').film;
    assert.equal(new Set(imported.map((entry:any)=>readFileSync(join(profile,'images',entry.film.backdropPath)).toString('hex'))).size,3,'three poster-only season galleries must select three different landscape image bytes');
    for(const n of [1,2,3]){const film=imported.find((entry:any)=>entry.film.externalId===`1396:season:${n}`).film;await route(`/film/${film.id}`,"!!document.querySelector('.film-title')");await waitFor(`document.querySelector('.hero-layer:last-child')?.style.backgroundImage.includes(${JSON.stringify(film.backdropPath)})`);await shot(`23-${n}-allocated-landscape`);}
    checks.push('three seasons without own backgrounds use three distinct actual landscape bitmaps; gallery order and single import do not choose one shared first image');
    const peakyTv=await js("window.cinema.metadata.candidate('60574','tv').then(c=>window.cinema.library.importCandidate(c))");const peakyMovie=await js("window.cinema.metadata.candidate('900001','movie').then(c=>window.cinema.library.importCandidate(c))");extraFilmIds.push(peakyTv.film.id,peakyMovie.film.id);
    await route('/library',"!!document.querySelector('[aria-label=搜索影视库]')");await waitFor(`window.cinema.library.list({}).then(rows=>rows.some(e=>e.film.id===${JSON.stringify(peakyMovie.film.id)} && e.film.series?.relatedTv?.tvId==='60574'))`);
    await js("[...document.querySelectorAll('[aria-label=影视库视图] button')].find(b=>b.textContent.trim()==='系列文件夹').click()");await waitFor("[...document.querySelectorAll('.series-folder-card')].some(b=>b.textContent.includes('浴血黑帮') && b.textContent.includes('2 部'))");await shot('28-inferred-tv-film-folder');
    await route(`/film/${peakyMovie.film.id}`,"!!document.querySelector('.film-title')");assert.equal(await js("document.querySelectorAll('.artwork-source').length"),0);await shot('29-inferred-film-clean-detail');
    checks.push('Peaky Blinders TV plus independently imported film grouped through TMDB credits/keyword evidence in real UI/IPC, without a hardcoded franchise rule');
    assert.ok(noStill.backdropPath.startsWith('backdrop/series/1396/'));assert.ok(noStill.posterPath);
    await route(`/film/${noStill.id}`,"!!document.querySelector('.film-title')");
    await waitFor(`document.querySelector('.hero-layer:last-child')?.style.backgroundImage.includes(${JSON.stringify(noStill.backdropPath)})`);
    assert.equal(await js("/季份未标注|按季分配/.test(document.body.innerText)"),false);
    await shot('23-season-series-backdrop');
    checks.push('poster-only season gallery automatically uses a scoped whole-series landscape image without technical provenance clutter');
    const artworkChoices=await js(`window.cinema.metadata.artwork(${JSON.stringify(tv.id)})`);
    assert.ok(artworkChoices.some((choice:any)=>choice.kind==='still'));
    const selectedArt=artworkChoices.find((choice:any)=>choice.kind==='backdrop'&&choice.scope==='season')??artworkChoices.find((choice:any)=>choice.kind==='backdrop');assert.ok(selectedArt);
    await js(`window.cinema.metadata.selectArtwork(${JSON.stringify(tv.id)},'backdrop',${JSON.stringify(selectedArt.path)})`);
    const lockedArt=await js(`window.cinema.metadata.refresh(${JSON.stringify(tv.id)})`);assert.ok(lockedArt.backdropPath.includes('/manual/'));
    await route(`/film/${tv.id}`,"!!document.querySelector('.film-title')");
    await js("[...document.querySelectorAll('summary')].find(b=>b.textContent.includes('更多操作')).click()");
    await js("[...document.querySelectorAll('button')].find(b=>b.textContent.trim()==='在线剧照').click()");
    await waitFor("document.querySelectorAll('.artwork-gallery img').length>0");await delay(300);await shot('24-online-stills');
    await js("document.querySelector('.modal [aria-label=关闭]').click()");await waitFor("!document.querySelector('.modal')");
    await js(`window.cinema.library.assignFranchise(${JSON.stringify([tv.id,second.id,movieGroup.id])},'关联剧集与衍生电影（系列）')`);
    await route('/library',"!!document.querySelector('[aria-label=搜索影视库]')");
    await js("[...document.querySelectorAll('[aria-label=影视库视图] button')].find(b=>b.textContent.trim()==='系列文件夹').click()");
    await waitFor("!!document.querySelector('.series-folder-card')");await shot('25-universe-folders');
    assert.equal(await js("[...document.querySelectorAll('.series-folder-card strong')].find(n=>n.textContent.includes('关联剧集与衍生电影'))?.textContent"),'关联剧集与衍生电影');
    assert.equal((await js(`window.cinema.library.detail(${JSON.stringify(tv.id)})`)).film.series.franchise.title,'关联剧集与衍生电影（系列）');
    await js("[...document.querySelectorAll('.series-folder-card')].find(b=>b.textContent.includes('关联剧集与衍生电影')).click()");
    await waitFor("document.querySelectorAll('.poster-title').length===3");await shot('26-universe-contents');
    await js("[...document.querySelectorAll('[aria-label=影视库视图] button')].find(b=>b.textContent.trim()==='逐季').click()");
    await route('/settings',"!!document.querySelector('#updates')");assert.equal((await js('window.cinema.updates.status()')).preferences.automatic,true);
    assert.equal((await js('window.cinema.updates.status()')).preferences.mirror,'auto');
    const timedOut=await js('window.cinema.updates.check()');assert.equal(timedOut.phase,'error');assert.ok(timedOut.error.includes('检查更新连接超时'),timedOut.error);
    await waitFor("document.querySelector('#updates .field-error')?.textContent.includes('检查更新连接超时')");
    const updateRequestsBeforeSaving=cloudFixture.updateRequests();
    await js("(()=>{const select=document.querySelector('[aria-label=更新下载来源]');select.value='https://ghfast.top/';select.dispatchEvent(new Event('change',{bubbles:true}));})()");
    await waitFor("window.cinema.updates.status().then(s=>s.preferences.mirror==='https://ghfast.top/')");
    await waitFor("!document.querySelector('#updates .field-error') && [...document.querySelectorAll('.toast')].some(n=>n.textContent.includes('镜像设置已保存'))");
    await js("(()=>{const select=document.querySelector('[aria-label=更新下载来源]');select.value='custom';select.dispatchEvent(new Event('change',{bubbles:true}));})()");
    await waitFor("!!document.querySelector('#updates input[placeholder]')");
    await js("(()=>{const input=document.querySelector('#updates input[placeholder]');Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set.call(input,'https://mirror.test/');input.dispatchEvent(new Event('input',{bubbles:true}));})()");
    await js("[...document.querySelectorAll('#updates button')].find(b=>b.textContent==='保存镜像').click()");
    await waitFor("window.cinema.updates.status().then(s=>s.preferences.mirror==='https://mirror.test/' && s.phase==='idle' && s.error===null)");
    assert.equal(cloudFixture.updateRequests(),updateRequestsBeforeSaving,'preset and custom saves must not make network requests');
    await js("(()=>{const select=document.querySelector('[aria-label=更新下载来源]');select.value='auto';select.dispatchEvent(new Event('change',{bubbles:true}));})()");
    await waitFor("window.cinema.updates.status().then(s=>s.preferences.mirror==='auto')");
    await js("document.querySelector('#updates').scrollIntoView({block:'start',behavior:'instant'})");await shot('27-update-settings');
    checks.push('cross-media universe folder and drill-down, retained canonical series, manual artwork lock survives refresh, memory-only still protocol rendered in Electron, update settings IPC/UI');
    checks.push('controlled update timeout is localized; preset/custom mirror saves clear old error, display saved confirmation and make zero network requests');

    for(const title of ['影墙排序10','影墙排序2','影墙排序']) {
      const entry=await js(`window.cinema.library.createManual({title:${JSON.stringify(title)},mediaType:'movie'})`);extraFilmIds.push(entry.film.id);
    }
    await route('/library',"!!document.querySelector('[aria-label=搜索影视库]')");
    await js("(()=>{const toggle=document.querySelector('[aria-controls=library-filters]');if(toggle.getAttribute('aria-expanded')!=='true')toggle.click();})()");
    await waitFor("!!document.querySelector('[aria-label=按系列筛选]')");
    await waitFor("[...document.querySelectorAll('[aria-label=按系列筛选] option')].some(o=>o.textContent==='影墙排序')");
    await js("(()=>{const input=document.querySelector('[aria-label=按系列筛选]');input.value=[...input.options].find(o=>o.textContent==='影墙排序').value;input.dispatchEvent(new Event('change',{bubbles:true}));})()");
    await waitFor("document.querySelector('.result-count')?.textContent==='3 部'");
    assert.deepEqual(await js("[...document.querySelectorAll('.poster-title')].map(n=>n.textContent)"),['影墙排序','影墙排序2','影墙排序10']);
    await shot('19-series-wall');
    await js("document.querySelector('.library-organize summary').click()");
    await js("document.querySelector('[aria-label=同系列聚合]').click()");
    await js("document.querySelector('[aria-label=同系列聚合]').click()");
    await js("document.querySelector('.library-organize summary').click()");

    await js("[...document.querySelectorAll('.poster-title')].find(node=>node.textContent==='影墙排序2').closest('a').click()");
    await waitFor("!!document.querySelector('.film-title')");
    await js("document.querySelector('.film-tools summary').click();document.querySelector('[aria-label=编辑影视资料]').click()");
    await waitFor("!!document.querySelector('#film-series')");
    await js("(()=>{for(const [id,value] of [['film-series','影墙自定义组'],['film-series-order','2']]){const input=document.getElementById(id);Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set.call(input,value);input.dispatchEvent(new Event('input',{bubbles:true}));}})()");
    await js("[...document.querySelectorAll('.modal-footer button')].find(button=>button.textContent.trim()==='保存').click()");
    await waitFor("!document.querySelector('.modal')");
    await route('/library',"!!document.querySelector('[aria-label=搜索影视库]')");
    await js("(()=>{const toggle=document.querySelector('[aria-controls=library-filters]');if(toggle.getAttribute('aria-expanded')!=='true')toggle.click();})()");
    await waitFor("!!document.querySelector('[aria-label=按系列筛选]')");
    await waitFor("[...document.querySelectorAll('[aria-label=按系列筛选] option')].some(option=>option.textContent==='影墙自定义组')");
    await js("(()=>{const input=document.querySelector('[aria-label=按系列筛选]');input.value=[...input.options].find(option=>option.textContent==='影墙自定义组').value;input.dispatchEvent(new Event('change',{bubbles:true}));})()");
    await waitFor("document.querySelector('.result-count')?.textContent==='1 部'");
    assert.equal(await js("document.querySelector('.poster-title').textContent"),'影墙排序2');
    checks.push('manual series name and order saved through metadata edit dialog, persisted and exposed as a series category');
    await js("(()=>{const input=document.querySelector('[aria-label=按系列筛选]');input.value='tmdb:tv:1396';input.dispatchEvent(new Event('change',{bubbles:true}));})()");
    await waitFor("document.querySelector('.result-count')?.textContent==='7 部'");
    const tvNames=await js("[...document.querySelectorAll('.poster-title')].map(n=>n.textContent)");
    assert.equal(tvNames[0],'绝命毒师');assert.ok(tvNames[1].includes('第1季'));assert.ok(tvNames[6].includes('第6季'));
    assert.equal((await js(`window.cinema.library.detail(${JSON.stringify(data.films[1].film.id)})`)).film.series.key,'tmdb:collection:234');
    checks.push('series filter and automatic wall grouping keep film 1/2/10 and TV whole/1..6 adjacent in ascending order');
    await route(`/film/${data.films[1].film.id}`,"!!document.querySelector('.film-title')");
    await js("document.querySelector('.film-tools summary').click();document.querySelector('[aria-label=编辑影视资料]').click()");
    await waitFor("document.querySelector('#film-series')?.value==='黑客帝国系列'");
    await js("(()=>{const input=document.querySelector('#film-series-order');Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set.call(input,'2');input.dispatchEvent(new Event('input',{bubbles:true}));})()");
    await js("[...document.querySelectorAll('.modal-footer button')].find(button=>button.textContent.trim()==='保存').click()");
    await waitFor("!document.querySelector('.modal')");
    const manualOrder=await js(`window.cinema.metadata.refresh(${JSON.stringify(data.films[1].film.id)})`);
    assert.equal(manualOrder.series.key,'tmdb:collection:234');assert.equal(manualOrder.series.order,2);
    checks.push('editing only installment order retains the official series association and survives external metadata refresh');

    const preservedBefore=await js(`window.cinema.library.detail(${JSON.stringify(tv.id)})`);
    const totalBefore=await js('window.cinema.library.stats().then(value=>value.totalFilms)');
    cloudFixture.addRefreshResource();cloudFixture.setRefreshFailure(true);
    await route('/library',"!!document.querySelector('[aria-label=刷新全部影视资料和夸克信息]')");
    await js("(()=>{const input=document.querySelector('[aria-label=搜索影视库]');Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set.call(input,'影墙排序2');input.dispatchEvent(new Event('input',{bubbles:true}));})()");
    await waitFor("document.querySelector('.result-count')?.textContent==='1 部'");
    await js("document.querySelector('[aria-label=刷新全部影视资料和夸克信息]').click()");
    await waitFor("document.querySelector('[aria-label=刷新全部影视资料和夸克信息]').disabled");
    await route('/watchlist',"!!document.querySelector('.gallery-heading')");
    await waitFor('window.cinema.library.refreshStatus().then(value=>value.finishedAt && !value.busy)');
    const bulk=await js('window.cinema.library.refreshStatus()');
    assert.equal(bulk.total,totalBefore);assert.equal(bulk.completed,totalBefore);assert.equal(bulk.failed,1);
    assert.equal(bulk.quark.state,'updated');assert.equal(bulk.errors[0].title,'搏击俱乐部');
    const preservedAfter=await js(`window.cinema.library.detail(${JSON.stringify(tv.id)})`);
    for(const field of ['id','collectedAt','watchStatus','watchedAt','personalRating','favoriteReason','personalReview','collectionIds','createdAt','updatedAt'])
      assert.deepEqual(preservedAfter.entry[field],preservedBefore.entry[field]);
    assert.ok(preservedAfter.cloudResources.some((file:any)=>file.fileId==='sync-refresh' && file.technical.resolution==='2160p' && file.technical.videoCodec==='H.265 / HEVC'));
    await route('/library',"!!document.querySelector('[aria-label=全部刷新进度]')");
    await waitFor("document.querySelector('[aria-label=全部刷新进度]').textContent.includes('失败 1 部')");
    await js("document.querySelector('[aria-label=全部刷新进度] details summary').click()");
    await shot('24-library-refresh-result');
    cloudFixture.setRefreshFailure(false);
    await js("document.querySelector('[aria-label=刷新全部影视资料和夸克信息]').click()");
    await waitFor(`window.cinema.library.refreshStatus().then(value=>value.id>${bulk.id} && value.finishedAt && !value.busy)`);
    const retried=await js('window.cinema.library.refreshStatus()');
    assert.equal(retried.failed,0);assert.equal(retried.total,totalBefore);assert.ok(retried.updated>0);assert.ok(retried.skipped>0);
    assert.equal((await js(`window.cinema.library.detail(${JSON.stringify(data.films[1].film.id)})`)).film.series.order,2);
    assert.equal((await js(`window.cinema.library.detail(${JSON.stringify(data.films[1].film.id)})`)).entry.personalRating,9);
    checks.push('library toolbar refresh covers all films under a one-result filter, reads incremental Quark technical data, survives route changes, preserves personal data/manual series, reports one failure and retries successfully');
    await js('window.cinema.quarkWeb.disconnect()');
    assert.equal((await js(`window.cinema.library.detail(${JSON.stringify(tv.id)})`)).cloudResources.every((file:any)=>!file.active),true);



  }
  await route('/settings', "!!document.querySelector('#data')");
  await js("document.querySelector('#data').scrollIntoView({block:'start',behavior:'instant'})");
  await shot('31-desktop-tv-transfer');
  const originalFolderDialog=dialog.showOpenDialog;
  try {
    // Only the OS folder chooser is controlled; the renderer, preload, IPC and
    // production SQLite export service execute normally against this profile.
    dialog.showOpenDialog=(async()=>({canceled:false,filePaths:[output]})) as typeof dialog.showOpenDialog;
    await js("[...document.querySelectorAll('#data button')].find(b=>b.textContent.trim()==='导出到电视').click()");
    let file:string|undefined;
    for(let attempt=0;attempt<100&&!file;attempt++){file=readdirSync(output).find(name=>name.startsWith('My-Cinema-Transfer-')&&name.endsWith('.json'));if(!file)await delay(50);}
    assert.ok(file,'the actual settings action must write a migration file');
    const exported=JSON.parse(readFileSync(join(output,file),'utf8'));
    assert.equal(exported.format,'my-cinema-export');assert.equal(exported.formatVersion,2);
    assert.ok(Array.isArray(exported.quarkTransfer.files));assert.equal(exported.films.length,(await js('window.cinema.library.stats()')).totalFilms);
    assert.equal(exported.settings,undefined);
    checks.push('TV migration file exported through the actual settings action, preload and IPC with no login settings');
  } finally {dialog.showOpenDialog=originalFolderDialog;}
  // Mutations stay within this disposable profile's explicitly seeded or imported test entries.
  const testFilmIds = [...data.films.map((item) => item.film.id), data.missing.film.id, ...extraFilmIds];
  await js(`Promise.all(${JSON.stringify(testFilmIds)}.map(id => window.cinema.library.removeFilm(id)))`);
  await route('/', "!!document.querySelector('.hero-empty-title')");
  assert.equal(await js("document.querySelectorAll('.rail-item').length"), 0);
  await shot('10-home-empty');
  if (fixtureArtwork) {
    const {db}=openLibraryDatabase(join(profile,'library.db'));
    const repo=new LibraryRepository(db),images=compositionImages(profile);
    const ids=await seedComposition(new LibraryService({repo,images}),images);
    db.close();
    win.webContents.reload();
    await route('/',"document.querySelector('.hero-title')?.textContent==='沙丘 2'");
    await waitFor("document.querySelector('.rail-item[aria-current=true] img')?.naturalWidth > 0");
    const rail = await js(`window.cinema.library.home().then(({recent}) => recent.map(({film}) => film.title))`);
    assert.equal(rail.length, 12);
    assert.equal(rail.filter((title: string) => title.startsWith('绝命毒师')).length, 3);
    assert.deepEqual(await js("Array.from(document.querySelectorAll('.home-curation h2'),heading=>heading.textContent)"), ['专题', '想看']);
    for(const [width,height] of [[1440,900],[1920,1080],[1024,680]]){
      await shot(`composition-home-${width}`,width,height);
      const home = await js(`({
        stage: document.querySelector('.hero-stage').getBoundingClientRect().bottom,
        rail: document.querySelector('.focus-rail-wrap').getBoundingClientRect().top,
        title: document.querySelector('.hero-title').getBoundingClientRect().top,
        curation: document.querySelector('.home-curation').getBoundingClientRect().top,
      })`);
      assert.ok(home.rail < home.title && home.title < home.stage && home.stage >= height - 1,
        'the recent rail and focused title share the original full-window stage');
      assert.ok(home.curation >= home.stage - 1, 'collections and watchlist follow the stage');
    }
    win.setContentSize(1440,900);
    await route('/library',"!!document.querySelector('.editorial-library')");
    await js("document.querySelector('.library-view-switch button:first-of-type').click()");
    await waitFor("document.querySelectorAll('.work-card').length===2");
    for(const [width,height] of [[1440,900],[1920,1080],[1024,680]])await shot(`composition-library-${width}`,width,height);
    win.setContentSize(1440,900);
    await js("document.querySelector('.work-card').focus();document.querySelector('.work-card').click()");
    await waitFor("!!document.querySelector('.folder-breadcrumb')&&document.querySelectorAll('a.poster-card').length===3");
    await shot('composition-work-seasons');
    await js("document.querySelector('.folder-breadcrumb button').click()");
    await waitFor("document.activeElement?.matches('button.work-card')");
    await js("document.querySelector('[aria-controls=library-filters]').click()");
    await waitFor("document.querySelector('.library-filter-panel select')===document.activeElement");
    await shot('composition-filter');
    win.webContents.sendInputEvent({type:'keyDown',keyCode:'Escape'});
    win.webContents.sendInputEvent({type:'keyUp',keyCode:'Escape'});
    await waitFor("document.activeElement?.matches('[aria-controls=library-filters]')");
    await route(`/film/${ids.dune2}`,"document.querySelector('.film-title')?.textContent==='沙丘 2'");
    await waitFor("document.querySelector('.feature-logo')?.naturalWidth > 0 && !!document.querySelector('.credit-strip')");
    await waitFor("!!document.querySelector('.film-related-link')");
    for(const [width,height] of [[1440,900],[1920,1080],[1024,680]])await shot(`composition-detail-${width}`,width,height);
    win.setContentSize(1440,900);
    await route(`/film/${ids.breaking1}`,"!!document.querySelector('.film-episode-list')");
    await waitFor("document.querySelectorAll('.film-season-links .chip').length===3");
    await js("document.getElementById('seasons').scrollIntoView({block:'start',behavior:'instant'})");
    await shot('composition-detail-seasons');
    checks.push('original full-window home and recent-season order, grouped library and detail with cached TMDB logos, resource facts, focus restoration, anchored filters and credits');
  }
  assert.deepEqual(errors, []);
  writeFileSync(join(output, 'report.json'), JSON.stringify({ platform:process.platform, headless:process.argv.includes('--headless'), sandboxDisabled:process.argv.includes('--no-sandbox'), artworkDir, quarkFixture, quarkSyncFixture, actualAccountVerified:false, checks, errors, geometry }, null, 2));
  console.log('[desktop-smoke] PASS', JSON.stringify({ output, checks }));
  app.quit();
}

seed().then((data) => {
  let primaryWindowHandled = false;
  app.on('browser-window-created', (_event, win) => {
    if (primaryWindowHandled) return;
    primaryWindowHandled = true;
    win.webContents.on('console-message', (event) => {
      if (event.level === 'error') errors.push(event.message);
    });
    win.webContents.once('did-finish-load', () => {
      void verify(win, data).catch((error) => { console.error('[desktop-smoke] FAILED', error, errors); app.exit(1); });
    });
  });
  if(quarkSyncFixture) {
    assert.equal(process.argv.includes('--quark-web-probe'),false,'controlled and live network probes must run in separate profiles');
    void app.whenReady().then(()=>{cloudFixture=installQuarkSyncFixture(profile);}).catch(error=>{console.error('[sync-fixture] setup failed',error);app.exit(1);});
  }
  // Load the real production entry after selecting the disposable userData.
  require(join(root, 'dist-electron', 'main.cjs'));
}).catch((error) => { console.error(error); app.exit(1); });
// Includes multi-size captures and functional checks across all seven pages.
setTimeout(() => { console.error('[desktop-smoke] timeout'); app.exit(1); }, 180_000).unref();
