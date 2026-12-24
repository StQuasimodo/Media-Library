import type {
  AvailabilityStatus,
  EntryPatch,
  MediaType,
  MetadataCandidate,
  WatchStatus,
} from '../shared/types';
import type { QuarkResourceInfo } from '../shared/quarkResource';

export const STUDIO_ARTWORK_ORIGIN = 'https://studio-fixture.local/artwork';

export interface StudioFilmFixture {
  externalId: string;
  mediaType: MediaType;
  title: string;
  originalTitle: string | null;
  year: number;
  runtime: number | null;
  genres: string[];
  overview: string;
  tagline: string | null;
  originalLanguage: string;
  posterFile: string | null;
  backdropFile: string | null;
  backdropScope?: 'season' | 'series';
  series?: MetadataCandidate['series'];
  entry: EntryPatch & { watchStatus: WatchStatus };
  resources?: Array<{
    resourceName: string;
    shareUrl: string;
    accessCode?: string | null;
    qualityLabel?: string | null;
    versionLabel?: string | null;
    subtitleLabel?: string | null;
    audioLabel?: string | null;
    notes?: string | null;
    availabilityStatus?: AvailabilityStatus;
  }>;
  cloudFiles?: Array<{
    fileId: string;
    name: string;
    path: string;
    size: number;
    season: number | null;
    episode: number | null;
    technical: QuarkResourceInfo;
  }>;
}

export interface StudioCollectionFixture {
  name: string;
  description: string;
  filmTitles: string[];
}

export const STUDIO_SAMPLE_FILMS: StudioFilmFixture[] = [
  {
    // Imported oldest so the rail places it last while verifying missing-artwork fallbacks.
    externalId: '990001',
    mediaType: 'movie',
    title: '没有剧照的电影',
    originalTitle: 'A Film Without Stills',
    year: 1999,
    runtime: 92,
    genres: ['剧情', '独立'],
    overview: '用于验证缺失海报与背景图时，首页、海报墙、想看与详情页的文字排版和渐变降级展示。',
    tagline: null,
    originalLanguage: 'zh',
    posterFile: null,
    backdropFile: null,
    entry: {
      personalRating: 7,
      watchStatus: 'want',
      favoriteReason: '保留一部无图样本，检验缺省视觉层次。',
      personalReview: null,
    },
  },
  {
    externalId: '70523:season:2',
    mediaType: 'tv',
    title: '暗黑 · 第2季',
    originalTitle: 'Dark · Season 2',
    year: 2019,
    runtime: 56,
    genres: ['悬疑', '科幻', '剧情'],
    overview: '末日倒计时迫近，温登小镇跨越数个世代的时间闭环逐渐收拢。',
    tagline: '一切皆有关联。',
    originalLanguage: 'de',
    posterFile: 'interstellar.jpg',
    backdropFile: 'backdrop.jpg',
    backdropScope: 'season',
    series: { key: 'tmdb:tv:70523', title: '暗黑', order: 2 },
    entry: {
      personalRating: null,
      watchStatus: 'want',
      favoriteReason: '等有完整周末再一口气重刷第二季。',
      personalReview: null,
    },
  },
  {
    externalId: '70523:season:1',
    mediaType: 'tv',
    title: '暗黑 · 第1季',
    originalTitle: 'Dark · Season 1',
    year: 2017,
    runtime: 53,
    genres: ['悬疑', '科幻', '剧情'],
    overview: '德国小镇温登接连发生失踪案，四个家庭隐秘的过往与洞穴深处的时间裂隙浮出水面。',
    tagline: '问题不是在哪里，而是在何时。',
    originalLanguage: 'de',
    posterFile: 'interstellar.jpg',
    backdropFile: 'backdrop.jpg',
    backdropScope: 'season',
    series: { key: 'tmdb:tv:70523', title: '暗黑', order: 1 },
    entry: {
      personalRating: 9,
      watchStatus: 'watched',
      favoriteReason: '精密的叙事结构与克制的雨夜氛围。',
      personalReview: '第一季的配乐与时间线草图非常耐看。',
    },
    cloudFiles: [
      {
        fileId: 'studio-fid-dark-s01e01',
        name: 'Dark.S01E01.2017.2160p.NF.WEB-DL.H265.10bit.HDR.DDP5.1.Atmos.CHS.mkv',
        path: '/Studio样本/剧集/Dark.S01/Dark.S01E01.2017.2160p.NF.WEB-DL.H265.10bit.HDR.DDP5.1.Atmos.CHS.mkv',
        size: 4_820_112_384,
        season: 1,
        episode: 1,
        technical: {
          resolution: '2160p',
          source: 'WEB-DL',
          videoCodec: 'HEVC',
          encoder: null,
          bitDepth: 10,
          hdr: ['HDR10'],
          audioCodecs: ['DDP', 'Atmos'],
          audioChannels: ['5.1'],
          audioLanguages: ['德语'],
          subtitles: ['简中字幕'],
          editions: [],
          frameRate: null,
          bitRate: null,
          container: 'MKV',
        },
      },
      {
        fileId: 'studio-fid-dark-s01e02',
        name: 'Dark.S01E02.2017.2160p.NF.WEB-DL.H265.10bit.HDR.DDP5.1.Atmos.CHS.mkv',
        path: '/Studio样本/剧集/Dark.S01/Dark.S01E02.2017.2160p.NF.WEB-DL.H265.10bit.HDR.DDP5.1.Atmos.CHS.mkv',
        size: 4_512_903_168,
        season: 1,
        episode: 2,
        technical: {
          resolution: '2160p',
          source: 'WEB-DL',
          videoCodec: 'HEVC',
          encoder: null,
          bitDepth: 10,
          hdr: ['HDR10'],
          audioCodecs: ['DDP', 'Atmos'],
          audioChannels: ['5.1'],
          audioLanguages: ['德语'],
          subtitles: ['简中字幕'],
          editions: [],
          frameRate: null,
          bitRate: null,
          container: 'MKV',
        },
      },
    ],
  },
  {
    externalId: '550',
    mediaType: 'movie',
    title: '搏击俱乐部',
    originalTitle: 'Fight Club',
    year: 1999,
    runtime: 139,
    genres: ['剧情', '惊悚'],
    overview: '长期失眠的白领在旅途中结识肥皂商泰勒，两人建立起地下搏击俱乐部，事态逐渐失控。',
    tagline: 'Mischief. Mayhem. Soap.',
    originalLanguage: 'en',
    posterFile: 'fight.jpg',
    backdropFile: 'backdrop.jpg',
    entry: {
      personalRating: 8.5,
      watchStatus: 'dropped',
      favoriteReason: '冷峻的镜头语言与犀利的现代性讽刺。',
      personalReview: '样本状态覆盖：已标记为暂不观看以检验筛选器。',
    },
    resources: [
      {
        resourceName: '搏击俱乐部 1080p 蓝光中英双字（样本失效条目）',
        shareUrl: 'https://pan.quark.cn/s/studio-sample-fight-1080p',
        qualityLabel: '1080p',
        versionLabel: 'BluRay',
        subtitleLabel: '中英双字',
        audioLabel: '英语原声',
        notes: 'AI Studio 预览样本链接，非真实个人网盘资源。',
        availabilityStatus: 'unavailable',
      },
    ],
  },
  {
    externalId: '604',
    mediaType: 'movie',
    title: '黑客帝国2：重装上阵',
    originalTitle: 'The Matrix Reloaded',
    year: 2003,
    runtime: 138,
    genres: ['动作', '科幻'],
    overview: '机械大军逼近人类最后的避难所锡安，尼奥必须在母体深处寻找破局之路。',
    tagline: 'Free your mind.',
    originalLanguage: 'en',
    posterFile: 'matrix.jpg',
    backdropFile: 'backdrop.jpg',
    series: { key: 'tmdb:collection:2344', title: '黑客帝国系列', order: 2 },
    entry: {
      personalRating: 8,
      watchStatus: 'watching',
      favoriteReason: '高速公路追逐段落依然是动作调度典范。',
      personalReview: null,
    },
  },
  {
    externalId: '603',
    mediaType: 'movie',
    title: '黑客帝国',
    originalTitle: 'The Matrix',
    year: 1999,
    runtime: 136,
    genres: ['动作', '科幻'],
    overview: '程序员尼奥发现习以为常的现实世界竟是智能机器构建的虚拟母体，从此踏上觉醒之路。',
    tagline: 'Welcome to the Real World.',
    originalLanguage: 'en',
    posterFile: 'matrix.jpg',
    backdropFile: 'backdrop.jpg',
    series: { key: 'tmdb:collection:2344', title: '黑客帝国系列', order: 1 },
    entry: {
      personalRating: 9.2,
      watchStatus: 'watched',
      favoriteReason: '赛博美学、哲学命题与动作美学的里程碑。',
      personalReview: '每十年重看都有新的细节。',
    },
    resources: [
      {
        resourceName: '黑客帝国 4K UHD Remux 杜比视界（预览样本）',
        shareUrl: 'https://pan.quark.cn/s/studio-sample-matrix-4k',
        accessCode: 'demo',
        qualityLabel: '4K',
        versionLabel: 'UHD Remux',
        subtitleLabel: '内封特效中字',
        audioLabel: 'Dolby Atmos',
        notes: 'AI Studio 预览样本条目，用于展示标签、提取码复制与状态切换。',
        availabilityStatus: 'available',
      },
    ],
  },
  {
    externalId: '157336',
    mediaType: 'movie',
    title: '星际穿越',
    originalTitle: 'Interstellar',
    year: 2014,
    runtime: 169,
    genres: ['科幻', '冒险', '剧情'],
    overview: '近未来地球陷入生态危机，前宇航员库珀穿越土星附近的虫洞，为人类寻找新的家园。',
    tagline: 'Mankind was born on Earth. It was never meant to die here.',
    originalLanguage: 'en',
    posterFile: 'interstellar.jpg',
    backdropFile: 'backdrop.jpg',
    entry: {
      personalRating: 9,
      watchStatus: 'want',
      favoriteReason: '管风琴配乐与 IMAX 宇宙尺度的极致体验。',
      personalReview: '留给大屏与安静的夜晚重温。',
    },
    cloudFiles: [
      {
        fileId: 'studio-fid-interstellar-imax',
        name: 'Interstellar.2014.IMAX.2160p.UHD.BluRay.REMUX.HEVC.10bit.HDR10.DTS-HD.MA.5.1.mkv',
        path: '/Studio样本/电影/Interstellar.2014/Interstellar.2014.IMAX.2160p.UHD.BluRay.REMUX.HEVC.10bit.HDR10.DTS-HD.MA.5.1.mkv',
        size: 72_418_291_712,
        season: null,
        episode: null,
        technical: {
          resolution: '2160p',
          source: 'UHD BluRay',
          videoCodec: 'HEVC',
          encoder: null,
          bitDepth: 10,
          hdr: ['HDR10'],
          audioCodecs: ['DTS-HD MA'],
          audioChannels: ['5.1'],
          audioLanguages: ['英语'],
          subtitles: [],
          editions: ['IMAX', 'Remux'],
          frameRate: null,
          bitRate: null,
          container: 'MKV',
        },
      },
    ],
  },
  {
    // Imported newest so it becomes the default featured film on Home with full widescreen artwork.
    externalId: '27205',
    mediaType: 'movie',
    title: '盗梦空间',
    originalTitle: 'Inception',
    year: 2010,
    runtime: 148,
    genres: ['科幻', '动作', '悬疑'],
    overview: '窃梦专家柯布受托深入目标潜意识植入一个念头，多层梦境的坍塌与往事幽灵交织成一场危险行动。',
    tagline: 'Your mind is the scene of the crime.',
    originalLanguage: 'en',
    posterFile: 'inception.jpg',
    backdropFile: 'backdrop.jpg',
    entry: {
      personalRating: 9.5,
      watchStatus: 'watched',
      favoriteReason: '层层嵌套的时间流速剪辑与克制的悲伤内核。',
      personalReview: '雨夜第一层到雪山第三层的交叉剪辑百看不厌。',
    },
    resources: [
      {
        resourceName: '盗梦空间 4K HDR10 蓝光原盘（预览样本）',
        shareUrl: 'https://pan.quark.cn/s/studio-sample-inception-4k',
        accessCode: 'in20',
        qualityLabel: '4K',
        versionLabel: 'UHD BluRay',
        subtitleLabel: '内封简繁中字',
        audioLabel: 'DTS-HD MA 5.1',
        notes: 'AI Studio 预览样本，非真实网盘分享链接。',
        availabilityStatus: 'available',
      },
      {
        resourceName: '盗梦空间 1080p 国英双语（未检查样本）',
        shareUrl: 'https://pan.quark.cn/s/studio-sample-inception-1080p',
        qualityLabel: '1080p',
        versionLabel: 'BluRay',
        subtitleLabel: '外挂双语字幕',
        audioLabel: '国英双语',
        availabilityStatus: 'unchecked',
      },
    ],
    cloudFiles: [
      {
        fileId: 'studio-fid-inception-4k',
        name: 'Inception.2010.2160p.UHD.BluRay.REMUX.HEVC.10bit.HDR10.DTS-HD.MA.5.1.CHS.mkv',
        path: '/Studio样本/电影/Inception.2010/Inception.2010.2160p.UHD.BluRay.REMUX.HEVC.10bit.HDR10.DTS-HD.MA.5.1.CHS.mkv',
        size: 64_182_931_456,
        season: null,
        episode: null,
        technical: {
          resolution: '2160p',
          source: 'UHD BluRay',
          videoCodec: 'HEVC',
          encoder: null,
          bitDepth: 10,
          hdr: ['HDR10'],
          audioCodecs: ['DTS-HD MA'],
          audioChannels: ['5.1'],
          audioLanguages: ['英语'],
          subtitles: ['简中字幕'],
          editions: ['Remux'],
          frameRate: null,
          bitRate: null,
          container: 'MKV',
        },
      },
    ],
  },
];

export const STUDIO_SAMPLE_COLLECTIONS: StudioCollectionFixture[] = [
  {
    name: '梦境与时间',
    description: '在梦境、虫洞与时间闭环里折叠记忆的科幻作品。',
    filmTitles: ['盗梦空间', '星际穿越', '暗黑 · 第1季'],
  },
  {
    name: '赛博与迷宫',
    description: '怀疑现实边界、反叛既有秩序的霓虹与暗夜影像。',
    filmTitles: ['黑客帝国', '黑客帝国2：重装上阵', '搏击俱乐部'],
  },
  {
    name: '周末重看清单',
    description: '适合关灯重温的经典片单。',
    filmTitles: ['盗梦空间', '黑客帝国'],
  },
];

export function fixtureArtworkUrl(file: string | null): string | null {
  return file ? `${STUDIO_ARTWORK_ORIGIN}/${file}` : null;
}

export function toMetadataCandidate(fixture: StudioFilmFixture): MetadataCandidate {
  return {
    source: 'tmdb',
    externalId: fixture.externalId,
    mediaType: fixture.mediaType,
    title: fixture.title,
    originalTitle: fixture.originalTitle,
    year: fixture.year,
    overview: fixture.overview,
    posterUrl: fixtureArtworkUrl(fixture.posterFile),
    backdropUrl: fixtureArtworkUrl(fixture.backdropFile),
    backdropScope: fixture.backdropScope,
    series: fixture.series ?? null,
    tagline: fixture.tagline,
    runtime: fixture.runtime,
    genres: fixture.genres,
    originalLanguage: fixture.originalLanguage,
    popularity: 100,
  };
}
