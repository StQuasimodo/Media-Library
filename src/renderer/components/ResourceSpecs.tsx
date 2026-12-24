import type { FilmDetail } from '@shared/types';
import { resourceInfoLabels } from '@shared/quarkResource';

export function ResourceSpecs({ detail }: { detail: Pick<FilmDetail, 'resources' | 'cloudResources'> | null }) {
  const file = detail?.cloudResources.find(resource => resource.active && resource.present);
  const shared = detail?.resources.find(resource => resource.availabilityStatus !== 'unavailable');
  const labels = file ? resourceInfoLabels(file.technical)
    : shared ? [shared.qualityLabel, shared.versionLabel, shared.audioLabel].filter((item): item is string => Boolean(item)) : [];
  return labels.length > 0
    ? <ul className="feature-specs" aria-label="已关联资源的规格" title={file ? '从资源文件名识别' : '来自资源记录'}>
        {[...new Set(labels)].slice(0,5).map(label => <li key={label}>{label}</li>)}
      </ul>
    : null;
}
