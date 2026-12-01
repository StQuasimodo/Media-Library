import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { ImageCache } from '../electron/main/services/imageCache';
import type { LibraryService } from '../electron/main/services/library';
import type { FilmPresentation } from '../src/shared/types';

const catalogue = [
  ['dune2','沙丘 2','Dune: Part Two',2024,['科幻','冒险'],'693134',166],
  ['dune','沙丘','Dune',2021,['科幻','冒险'],'438631',155],
  ['interstellar','星际穿越','Interstellar',2014,['科幻','冒险'],'157336',169],
  ['arrival','降临','Arrival',2016,['科幻','剧情'],'329865',116],
  ['blade2049','银翼杀手 2049','Blade Runner 2049',2017,['科幻','悬疑'],'335984',164],
  ['parasite','寄生虫','Parasite',2019,['剧情','惊悚'],'496243',132],
  ['mood','花样年华','In the Mood for Love',2000,['剧情','爱情'],'843',98],
  ['whiplash','爆裂鼓手','Whiplash',2014,['剧情','音乐'],'244786',107],
  ['spirited','千与千寻','Spirited Away',2001,['动画','奇幻'],'129',125],
] as const;

export function compositionImages(profile: string, root=process.cwd()) {
  return new ImageCache({root:join(profile,'images'),fetchImpl:(async(input:RequestInfo | URL)=>{
    const name = new URL(String(input)).pathname.split('/').at(-1) ?? '';
    if (!/^[a-z0-9.-]+$/.test(name)) return new Response('',{status:404});
    for (const path of [
      join(root,'tests','fixtures','frontend-artwork','composition',name),
      join(root,'tests','fixtures','frontend-artwork',name),
    ]) {
      try {
        return new Response(readFileSync(path),{headers:{'content-type':name.endsWith('.png')?'image/png':'image/jpeg'}});
      } catch { /* Try the next fixture folder. */ }
    }
    return new Response('',{status:404});
  }) as typeof fetch});
}

export async function seedComposition(library:LibraryService, art:ImageCache) {
  const image = (name:string)=>`https://image.tmdb.org/t/p/w500/${name}`;
  const references = new Map<string,string>();
  const overview = '保罗与弗雷曼人结盟。在预言、战争与家族命运的交汇处，他必须在私人情感和整个宇宙的未来之间作出选择。';
  const root = join(art.cacheRoot,'presentation');
  mkdirSync(root,{recursive:true});
  const store = (key:string,data:FilmPresentation) => writeFileSync(join(root,key+'.json'),JSON.stringify({fetchedAt:Date.now(),data}));
  const duneLogo=await art.store(image('dune2-logo-en.png'),'poster');
  const breakingLogo=await art.store(image('breaking-logo-en.png'),'poster');
  store('movie-693134-logo',{logoPath:duneLogo,credits:[],episodes:[]});
  store('movie-693134-work-zh-CN',{logoPath:duneLogo,episodes:[],credits:[
    {id:137427,name:'丹尼斯·维伦纽瓦',role:'导演',profilePath:null},
    {id:1190668,name:'提莫西·查拉梅',role:'保罗·厄崔迪',profilePath:null},
    {id:505710,name:'赞达亚',role:'契妮',profilePath:null},
    {id:933238,name:'丽贝卡·弗格森',role:'杰西卡夫人',profilePath:null},
    {id:1984,name:'乔什·布洛林',role:'格尼·哈莱克',profilePath:null},
  ]});
  store('tv-1396-logo',{logoPath:breakingLogo,credits:[],episodes:[]});
  store('tv-1396-1-zh-CN',{logoPath:breakingLogo,
    credits:[{id:17419,name:'布莱恩·克兰斯顿',role:'沃尔特·怀特',profilePath:null},{id:84497,name:'亚伦·保尔',role:'杰西·平克曼',profilePath:null}],
    episodes:[
      {number:1,title:'试播集',overview:'一位高中化学老师接到改变人生的诊断。',runtime:58},
      {number:2,title:'猫在袋里',overview:null,runtime:48},
      {number:3,title:'然后，袋在河里',overview:null,runtime:49},
    ]});
  for (const [index,[key,title,originalTitle,year,genres,externalId,runtime]] of catalogue.entries()) {
    const item = await library.importCandidate({
      source:'tmdb',popularity:1,externalId,title,originalTitle,year,mediaType:'movie',runtime,genres:[...genres],
      series:key.startsWith('dune')?{key:'tmdb:collection:726871',title:'沙丘系列',order:key==='dune'?1:2}:null,
      originalLanguage:'en',overview:key==='dune2'?overview:null,tagline:null,
      posterUrl:image(key+'.jpg'),
      backdropUrl:key==='dune2'||key==='interstellar'?image(key+'-backdrop.jpg'):null,
    },{collectedAt:new Date(Date.UTC(2026,10,30-index)).toISOString(),watchStatus:index===2||index===4?'watching':index%3===0?'watched':'want',
      personalRating:9-index*.1,favoriteReason:key==='dune2'?'沙漠的广袤与预言的重量，在同一幅画面里。':null});
    references.set(key,item.film.id);
  }
  for (const [prefix,title,original,base,year,seasonCount] of [
    ['breaking','绝命毒师','Breaking Bad','1396',2008,3],['saul','风骚律师','Better Call Saul','60059',2015,3],
  ] as const) {
    for (let season=1;season<=seasonCount;season++) {
      const item = await library.importCandidate({
        source:'tmdb',popularity:1,externalId:`${base}:season:${season}`,title:`${title} · 第${season}季`,originalTitle:original,
        year:year+season-1,mediaType:'tv',runtime:47,genres:['剧情','犯罪'],
        series:{key:`tmdb:tv:${base}`,title,order:season},originalLanguage:'en',overview:season===1&&prefix==='breaking'?'一位高中化学老师的人生在诊断公布之后发生转折。':null,
        tagline:null,posterUrl:image(prefix+'.jpg'),backdropUrl:null,
      },{collectedAt:new Date(Date.UTC(2026,10,prefix==='breaking'?28-season:23-season)).toISOString(),
        watchStatus:season===1&&prefix==='saul'?'watching':season===1?'watched':'want',personalRating:8.9});
      references.set(prefix+season,item.film.id);
    }
  }
  for (const [key,title,year] of [['matrix','黑客帝国',1999],['fight','搏击俱乐部',1999],['inception','盗梦空间',2010]] as const) {
    const item=library.createManualFilm({
      title,year,
      entry:{collectedAt:'2025-11-27T00:00:00.000Z',watchStatus:'want',personalRating:8.6},
    });
    await library.selectArtwork(item.film.id,'poster',image(key+'.jpg'),true);
    references.set(key,item.film.id);
  }
  library.createManualFilm({title:'没有配图的收藏',year:2012,entry:{watchStatus:'want',collectedAt:'2025-11-23T00:00:00.000Z'}});
  library.createResource({
    filmId:references.get('dune2')!, resourceName:'Dune: Part Two 2160p HDR10',
    shareUrl:'https://pan.quark.cn/s/composition-fixture',qualityLabel:'4K',versionLabel:'HDR10 · HEVC',audioLabel:'Dolby Atmos',
  });
  return Object.fromEntries(references);
}
