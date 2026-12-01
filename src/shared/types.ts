/**
 * Domain types shared by the Electron main process and the React renderer.
 * These describe persisted entities only; UI-only view models live in the renderer.
 */

export type MediaType = 'movie' | 'tv';

export type WatchStatus = 'want' | 'watching' | 'watched' | 'dropped';

/** A resource starts as `unchecked`; the app never claims a link works unless the user says so. */
export type AvailabilityStatus = 'unchecked' | 'available' | 'unavailable';

export type MetadataSource = 'tmdb' | 'manual';

/** Only Quark is supported by design. */
export type ResourceProvider = 'quark';

export type LibrarySort =
  | 'collected_desc'
  | 'collected_asc'
  | 'title_asc'
  | 'title_desc'
  | 'year_desc'
  | 'year_asc'
  | 'rating_desc';

export type PosterDensity = 'comfortable' | 'compact';

export type MetadataLanguage = 'zh-CN' | 'en-US';

export type MotionPreference = 'system' | 'reduce' | 'full';

export interface RelatedTv {tvId:string;title:string;source:'tmdb-evidence-v1';score:number;evidence:string[]}
export interface RelationshipHints {cast:number[];creators:number[];keywords:string[]}
export interface FilmSeries { key: string; title: string; order: number | null; customOrder?: boolean; franchise?: {key:string;title:string}|null; relatedTv?:RelatedTv; relationshipHints?:RelationshipHints }

export interface Film {
  id: string;
  title: string;
  originalTitle: string | null;
  year: number | null;
  overview: string | null;
  tagline: string | null;
  /** Path relative to the image cache root, e.g. `poster/ab/cd1234.jpg`. Never an absolute path. */
  posterPath: string | null;
  backdropPath: string | null;
  mediaType: MediaType;
  runtime: number | null;
  genres: string[];
  originalLanguage: string | null;
  series?: FilmSeries | null;
  metadataSource: MetadataSource;
  externalId: string | null;
  metadataUpdatedAt: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface CollectionEntry {
  id: string;
  filmId: string;
  film: Film;
  personalRating: number | null;
  watchStatus: WatchStatus;
  collectedAt: string;
  watchedAt: string | null;
  favoriteReason: string | null;
  personalReview: string | null;
  sortOrder: number;
  createdAt: string;
  updatedAt: string;
  collectionIds: string[];
}

export interface FilmCollection {
  id: string;
  name: string;
  description: string | null;
  coverPath: string | null;
  sortOrder: number;
  createdAt: string;
  updatedAt: string;
  filmCount: number;
  /** Cover image paths taken from the films inside, used when no explicit cover is set. */
  previewPosterPaths: string[];
}

export interface MediaResource {
  id: string;
  filmId: string;
  provider: ResourceProvider;
  resourceName: string;
  shareUrl: string;
  accessCode: string | null;
  qualityLabel: string | null;
  versionLabel: string | null;
  subtitleLabel: string | null;
  audioLabel: string | null;
  notes: string | null;
  availabilityStatus: AvailabilityStatus;
  createdAt: string;
  updatedAt: string;
}

export interface FilmDetail {
  film: Film;
  entry: CollectionEntry;
  collections: FilmCollection[];
  resources: MediaResource[];
  cloudResources: import('./quarkSync').QuarkCloudResource[];
}

export interface AppSettings {
  metadataLanguage: MetadataLanguage;
  defaultSort: LibrarySort;
  posterDensity: PosterDensity;
  motionPreference: MotionPreference;
}

export type MetadataCredentialState = 'configured' | 'missing' | 'unavailable' | 'unreadable';

export interface SettingsState {
  settings: AppSettings;
  /** True when a metadata API key is stored (the key itself is never sent to the renderer). */
  hasMetadataApiKey: boolean;
  metadataCredentialState: MetadataCredentialState;
  dataDirectory: string;
  appVersion: string;
  schemaVersion: number;
}

export interface LibraryStats {
  totalFilms: number;
  watchedFilms: number;
  watchingFilms: number;
  wantFilms: number;
  collectionCount: number;
  resourceCount: number;
}

export interface HomeShelf {
  title: string;
  filter: { genre?: string; decade?: number };
  entries: CollectionEntry[];
}

export interface FilmPresentation {
  logoPath: string | null;
  credits: { id: number; name: string; role: string; profilePath: string | null }[];
  episodes: { number: number; title: string; overview: string | null; runtime: number | null }[];
}

export interface HomePayload {
  /** Most recently collected title with a backdrop, used for the hero band. */
  featured: CollectionEntry | null;
  recent: CollectionEntry[];
  continuing: CollectionEntry[];
  next: CollectionEntry[];
  rated: CollectionEntry[];
  shelves: HomeShelf[];
  /** Latest want-to-watch entries from the whole library, independently of recent. */
  wantEntries: CollectionEntry[];
  collections: FilmCollection[];
  wantCount: number;
  stats: LibraryStats;
}

/* ------------------------------------------------------------------ */
/* Metadata (TMDB)                                                     */
/* ------------------------------------------------------------------ */

export interface MetadataSearchResult {
  source: MetadataSource;
  externalId: string;
  mediaType: MediaType;
  title: string;
  originalTitle: string | null;
  year: number | null;
  overview: string | null;
  posterUrl: string | null;
  popularity: number;
  aliases?: string[];
}

export interface MetadataCandidate extends MetadataSearchResult {
  /** Resolved means the gallery was checked, including an authoritative no-match. */
  posterSelection?: 'resolved' | 'unavailable';
  backdropSelection?: 'resolved' | 'unavailable';
  /** Whole-series artwork is a fallback, never a verified season image. */
  backdropScope?: 'season' | 'series';
  series?: FilmSeries | null;
  backdropUrl: string | null;
  tagline: string | null;
  runtime: number | null;
  genres: string[];
  originalLanguage: string | null;
}

export interface MetadataSearchOptions {
  query: string;
  mediaType: MediaType | 'all';
  year?: number | null;
  includeArtwork?: boolean;
}

/* ------------------------------------------------------------------ */
/* Command payloads                                                    */
/* ------------------------------------------------------------------ */

export interface FilmPatch {
  series?: FilmSeries | null;
  title?: string;
  originalTitle?: string | null;
  year?: number | null;
  overview?: string | null;
  tagline?: string | null;
  mediaType?: MediaType;
  runtime?: number | null;
  genres?: string[];
  originalLanguage?: string | null;
  posterPath?: string | null;
  backdropPath?: string | null;
}

export interface EntryPatch {
  personalRating?: number | null;
  watchStatus?: WatchStatus;
  collectedAt?: string;
  watchedAt?: string | null;
  favoriteReason?: string | null;
  personalReview?: string | null;
}

export interface CollectionPatch {
  name?: string;
  description?: string | null;
  coverPath?: string | null;
}

export interface ResourceInput {
  filmId: string;
  resourceName: string;
  shareUrl: string;
  accessCode?: string | null;
  qualityLabel?: string | null;
  versionLabel?: string | null;
  subtitleLabel?: string | null;
  audioLabel?: string | null;
  notes?: string | null;
  availabilityStatus?: AvailabilityStatus;
}

export interface LibraryQuery {
  search?: string;
  year?: number | null;
  watchStatus?: WatchStatus | 'all';
  collectionId?: string | null;
  sort?: LibrarySort;
}

export interface ImportRequest {
  candidate: MetadataCandidate;
  /** Optional personal data collected in the same flow. */
  entry?: EntryPatch;
}

export interface ImportResult {
  film: Film;
  entry: CollectionEntry;
  duplicate: boolean;
  /** Set when the poster/backdrop could not be cached; import still succeeded. */
  imageWarning: string | null;
}

export interface BackupResult {
  path: string;
  bytes: number;
  createdAt: string;
}

export interface ExportResult {
  path: string;
  bytes: number;
  includesSensitiveData: boolean;
}

export interface RestoreResult {
  restored: boolean;
  backupOfPrevious: string | null;
  relaunchRequired: boolean;
}

/* ------------------------------------------------------------------ */
/* Errors                                                              */
/* ------------------------------------------------------------------ */

export type AppErrorCode =
  | 'NO_API_KEY'
  | 'INVALID_API_KEY'
  | 'RATE_LIMITED'
  | 'NETWORK'
  | 'TIMEOUT'
  | 'NO_RESULTS'
  | 'BAD_RESPONSE'
  | 'NOT_FOUND'
  | 'VALIDATION'
  | 'DUPLICATE'
  | 'INTERNAL';

export interface SerializedError {
  code: AppErrorCode;
  message: string;
}

export interface MetadataSeason {
  number: number;
  name: string;
  year: number | null;
  episodeCount: number | null;
  overview: string | null;
  posterUrl: string | null;
  collectedFilmId?: string | null;
}
export interface MetadataSeasonList {
  seriesId: string;
  title: string;
  seasons: MetadataSeason[];
}
