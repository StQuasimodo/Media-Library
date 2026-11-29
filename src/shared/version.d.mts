export type ReleaseStage = 'alpha' | 'beta' | 'rc' | 'stable';

export function parseVersion(version: string): {
  major: number;
  minor: number;
  patch: number;
  stage: ReleaseStage;
  number: number;
};

export function compareVersions(left: string, right: string): number;

export function nextVersion(
  current: string,
  change?: 'patch' | 'minor' | 'major' | 'promote',
  stage?: ReleaseStage,
): string;
