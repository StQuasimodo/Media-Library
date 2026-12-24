import { randomUUID } from 'node:crypto';
import type { SqlDatabase } from '../../data/driver';
import type { QuarkFolder, QuarkNameHint } from '../../../../src/shared/quark';
import type { QuarkMatchEvent, QuarkMatchMode, QuarkMatchQuery, QuarkSyncGroup, QuarkSyncSource } from '../../../../src/shared/quarkSync';
import type { QuarkResourceInfo } from '../../../../src/shared/quarkResource';
import { normalTitle } from './matching';

export interface CloudFile extends QuarkNameHint {
  id: string; parentId: string; name: string; path: string;
  mediaType: QuarkMatchQuery['mediaType']; groupKey: string;
  size: number | null; technical: QuarkResourceInfo; directoryTitle?: string | null; revision?: string | null;
}
export interface StoredFile extends CloudFile { filmId: string | null; present: boolean }
export interface SyncState extends QuarkSyncSource { scope: string }
interface History extends QuarkMatchEvent { filmId: string; ids: string[]; snapshot: string | null }
export type MatchCache = Pick<QuarkSyncGroup, 'candidates' | 'error'>;
export class SyncRepository {
  constructor(private readonly db: SqlDatabase) {}
  state(): SyncState {
    this.db.prepare('INSERT OR IGNORE INTO quark_sync_source(id,scope,auto_import) VALUES (1,?,1)').run(randomUUID());
    const row = this.db.prepare('SELECT * FROM quark_sync_source WHERE id=1').get<any>()!;
    return { scope: row.scope, folder: row.folder_json ? JSON.parse(row.folder_json) : null,
      autoRead: Boolean(row.auto_read), autoImport: Boolean(row.auto_import), matchMode: row.match_mode, lastScanAt: row.last_scan_at };
  }
  configure(folder: QuarkFolder, autoRead: boolean, autoImport: boolean, mode: QuarkMatchMode = this.state().matchMode) {
    const previous=this.state();
    this.db.prepare('UPDATE quark_sync_source SET folder_json=?,auto_read=?,auto_import=?,match_mode=?,last_scan_at=? WHERE id=1')
      .run(JSON.stringify(folder), Number(autoRead), Number(autoImport), mode, previous.folder?.id===folder.id ? previous.lastScanAt : null);
  }
  reset() {
    this.state();
    const nextScope = randomUUID();
    this.db.transaction(() => {
      this.db.prepare('UPDATE quark_sync_source SET scope=?,folder_json=NULL,auto_import=0,last_scan_at=NULL WHERE id=1').run(nextScope);
      // Keep linked historical cloud files (film_id IS NOT NULL) so detail pages can
      // still show inactive legacy links, while pruning unlinked rows and stale choices.
      this.db.prepare('DELETE FROM quark_cloud_files WHERE scope!=? AND film_id IS NULL').run(nextScope);
      this.db.prepare('DELETE FROM quark_match_choices WHERE scope!=?').run(nextScope);
    });
  }
  files(scope: string, root: string, key?: string): StoredFile[] {
    return this.db.prepare(`SELECT file_id AS id,parent_id AS parentId,name,path,title,year,season,episode,
      size_bytes AS size,technical_json AS technical,media_type AS mediaType,group_key AS groupKey,film_id AS filmId,present,directory_title AS directoryTitle,revision FROM quark_cloud_files
      WHERE scope=? AND root_id=? AND present=1 ${key ? 'AND group_key=?' : ''} ORDER BY path`).all<any>(scope,root,...(key ? [key] : [])).map(row => ({ ...row, technical:JSON.parse(row.technical),present: Boolean(row.present) }));
  }
  replace(scope: string, root: string, files: CloudFile[], at: string, changed?: Set<string>) {
    this.db.transaction(() => {
      const previous = new Map(this.files(scope,root).map(file=>[file.id,file]));
      // Splitting a legacy series group must retain edited queries and ignore choices.
      const inherit=this.db.prepare(`INSERT OR IGNORE INTO quark_match_choices(scope,root_id,group_key,ignored,query_json,auto_hold)
        SELECT scope,root_id,?,ignored,query_json,auto_hold FROM quark_match_choices WHERE scope=? AND root_id=? AND group_key=?`);
      for (const file of files) {
        const old=previous.get(file.id);
        if (old && old.groupKey!==file.groupKey) inherit.run(file.groupKey,scope,root,old.groupKey);
      }
      this.db.prepare('UPDATE quark_cloud_files SET present=0 WHERE scope=? AND root_id=?').run(scope,root);
      const statement=this.db.prepare(`INSERT INTO quark_cloud_files
        (scope,file_id,root_id,parent_id,name,path,title,year,season,episode,media_type,group_key,seen_at,size_bytes,technical_json,directory_title,revision)
        VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(scope,file_id) DO UPDATE SET root_id=excluded.root_id,
        parent_id=excluded.parent_id,name=excluded.name,path=excluded.path,title=excluded.title,year=excluded.year,
        season=excluded.season,episode=excluded.episode,media_type=excluded.media_type,group_key=excluded.group_key,
        present=1,seen_at=excluded.seen_at,size_bytes=excluded.size_bytes,technical_json=excluded.technical_json,directory_title=excluded.directory_title,revision=excluded.revision`);
      for(const file of files) statement.run(scope,file.id,root,file.parentId,file.name,file.path,file.title,file.year,file.season,file.episode,file.mediaType,file.groupKey,at,file.size,JSON.stringify(file.technical),file.directoryTitle ?? null,file.revision ?? null);
      for(const key of changed ?? []) this.clearCache(scope,root,key);
      this.db.prepare('UPDATE quark_sync_source SET last_scan_at=? WHERE id=1 AND scope=?').run(at,scope);
    });
  }
  choice(scope: string, root: string, key: string): { filmId: string | null; ignored: boolean; hold: boolean; query: QuarkMatchQuery | null; cache: MatchCache | null } | null {
    const row=this.db.prepare('SELECT film_id,ignored,query_json,auto_hold,cache_json FROM quark_match_choices WHERE scope=? AND root_id=? AND group_key=?').get<any>(scope,root,key);
    return row ? { filmId: row.film_id, ignored: Boolean(row.ignored), hold: Boolean(row.auto_hold), query: row.query_json ? JSON.parse(row.query_json) : null,
      cache:row.cache_json ? JSON.parse(row.cache_json) : null } : null;
  }
  choicesByRoot(scope: string, root: string): Map<string, { filmId: string | null; ignored: boolean; hold: boolean; query: QuarkMatchQuery | null; cache: MatchCache | null }> {
    const rows = this.db.prepare('SELECT group_key,film_id,ignored,query_json,auto_hold,cache_json FROM quark_match_choices WHERE scope=? AND root_id=?').all<any>(scope, root);
    const map = new Map<string, { filmId: string | null; ignored: boolean; hold: boolean; query: QuarkMatchQuery | null; cache: MatchCache | null }>();
    for (const row of rows) {
      map.set(row.group_key, {
        filmId: row.film_id,
        ignored: Boolean(row.ignored),
        hold: Boolean(row.auto_hold),
        query: row.query_json ? JSON.parse(row.query_json) : null,
        cache: row.cache_json ? JSON.parse(row.cache_json) : null,
      });
    }
    return map;
  }
  choices(scope: string, root: string): Map<string, { filmId: string | null; ignored: boolean; query: QuarkMatchQuery | null }> {
    const rows = this.db
      .prepare('SELECT group_key,film_id,ignored,query_json FROM quark_match_choices WHERE scope=? AND root_id=?')
      .all<any>(scope, root);
    const map = new Map<string, { filmId: string | null; ignored: boolean; query: QuarkMatchQuery | null }>();
    for (const row of rows) {
      map.set(row.group_key, {
        filmId: row.film_id,
        ignored: Boolean(row.ignored),
        query: row.query_json ? JSON.parse(row.query_json) : null,
      });
    }
    return map;
  }
  setQuery(scope: string, root: string, key: string, query: QuarkMatchQuery) {
    this.db.prepare(`INSERT INTO quark_match_choices(scope,root_id,group_key,query_json) VALUES(?,?,?,?)
      ON CONFLICT(scope,root_id,group_key) DO UPDATE SET query_json=excluded.query_json`)
      .run(scope,root,key,JSON.stringify(query));
  }
  choose(scope: string, root: string, key: string, filmId: string | null, ignored: boolean, query: QuarkMatchQuery | null = null) {
    this.db.transaction(() => {
      this.db.prepare(`INSERT INTO quark_match_choices(scope,root_id,group_key,film_id,ignored,query_json) VALUES(?,?,?,?,?,?)
        ON CONFLICT(scope,root_id,group_key) DO UPDATE SET film_id=excluded.film_id,ignored=excluded.ignored,
        query_json=COALESCE(excluded.query_json,quark_match_choices.query_json)`)
        .run(scope,root,key,filmId,Number(ignored),query ? JSON.stringify(query) : null);
      this.db.prepare('UPDATE quark_cloud_files SET film_id=?,match_event=NULL WHERE scope=? AND root_id=? AND group_key=?').run(filmId,scope,root,key);
    });
  }

  hold(scope: string, root: string, key: string, value: boolean) {
    this.db.prepare(`INSERT INTO quark_match_choices(scope,root_id,group_key,auto_hold) VALUES(?,?,?,?)
      ON CONFLICT(scope,root_id,group_key) DO UPDATE SET auto_hold=excluded.auto_hold`).run(scope,root,key,Number(value));
  }

  saveCache(scope: string, root: string, key: string, cache: MatchCache) {
    this.db.prepare(`INSERT INTO quark_match_choices(scope,root_id,group_key,cache_json) VALUES(?,?,?,?)
      ON CONFLICT(scope,root_id,group_key) DO UPDATE SET cache_json=excluded.cache_json`).run(scope,root,key,JSON.stringify(cache));
  }
  clearCache(scope: string, root: string, key?: string) {
    this.db.prepare(`UPDATE quark_match_choices SET cache_json=NULL WHERE scope=? AND root_id=? ${key===undefined?'':'AND group_key=?'}`)
      .run(scope,root,...(key===undefined?[]:[key]));
  }

  remember(scope: string, root: string, items: StoredFile[], filmId: string, titles: string[]) {
    const insert = this.db.prepare('INSERT OR IGNORE INTO quark_match_memory VALUES(?,?,?,?,?)');
    for (const item of items) for (const value of [item.title, ...titles]) {
      const alias = normalTitle(value);
      if (alias.length >= 2) insert.run(scope,root,item.parentId,alias,filmId);
    }
  }

  memory(scope: string, root: string, items: StoredFile[], title: string) {
    const rows = this.db.prepare('SELECT parent_id AS parent, film_id AS filmId FROM quark_match_memory WHERE scope=? AND root_id=? AND alias=?')
      .all<{parent:string;filmId:string}>(scope,root,normalTitle(title));
    const parents = new Set(items.map(item=>item.parentId));
    const local = rows.filter(row=>parents.has(row.parent));
    return { local: local.length > 0, films: [...new Set((local.length ? local : rows).map(row=>row.filmId))] };
  }

  forget(scope: string, root: string, items: StoredFile[], filmId: string) {
    const remove = this.db.prepare('DELETE FROM quark_match_memory WHERE scope=? AND root_id=? AND parent_id=? AND film_id=? AND alias=?');
    for (const item of items) remove.run(scope,root,item.parentId,filmId,normalTitle(item.title));
  }

  linkAutomatically(scope: string, root: string, key: string, filmId: string, title: string, ids: string[], reason: string, snapshot: string | null) {
    if (!ids.length) return;
    const event=this.db.prepare(`INSERT INTO quark_match_history(scope,root_id,group_key,film_id,title,at,files,created_snapshot,reason)
      VALUES(?,?,?,?,?,?,?,?,?)`).run(scope,root,key,filmId,title,new Date().toISOString(),JSON.stringify(ids),snapshot,reason).lastInsertRowid;
    const assign=this.db.prepare('UPDATE quark_cloud_files SET film_id=?,match_event=? WHERE scope=? AND root_id=? AND file_id=? AND film_id IS NULL');
    for (const id of ids) assign.run(filmId,event,scope,root,id);
  }

  history(scope: string, root: string, id?: number): History[] {
    return this.db.prepare(`SELECT id,group_key AS key,film_id AS filmId,title,at,files,created_snapshot AS snapshot,reason,undone
      FROM quark_match_history WHERE scope=? AND root_id=? ${id === undefined ? '' : 'AND id=?'} ORDER BY id DESC LIMIT 50`)
      .all<any>(scope,root,...(id === undefined ? [] : [id])).map(row=>{
        const ids = JSON.parse(row.files) as string[];
        return {...row, ids, files:ids.length, created:Boolean(row.snapshot), undone:Boolean(row.undone)};
      });
  }

  undo(scope: string, root: string, event: History) {
    const groups=this.db.prepare('SELECT DISTINCT group_key AS key FROM quark_cloud_files WHERE scope=? AND root_id=? AND match_event=?')
      .all<{key:string}>(scope,root,event.id);
    const {changes}=this.db.prepare('UPDATE quark_cloud_files SET film_id=NULL,match_event=NULL WHERE scope=? AND root_id=? AND match_event=? AND film_id=?')
      .run(scope,root,event.id,event.filmId);
    for (const {key} of groups) this.hold(scope,root,key,true);
    if (changes) this.hold(scope,root,event.key,true);
    this.db.prepare('UPDATE quark_match_history SET undone=1 WHERE id=?').run(event.id);
    return changes;
  }

  closeHistory(scope: string, root: string, key: string) {
    this.db.prepare('UPDATE quark_match_history SET undone=1 WHERE scope=? AND root_id=? AND group_key=?').run(scope,root,key);
  }
}
