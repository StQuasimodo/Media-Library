const stages = ['alpha', 'beta', 'rc', 'stable'];
const pattern = /^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)(?:-(alpha|beta|rc)\.([1-9]\d*))?$/;

export function parseVersion(version) {
  const match = typeof version === 'string' && version.length <= 80 && pattern.exec(version);
  if (!match || match[0] !== version) throw new Error('版本号无效。');
  const [major, minor, patch, number] = [match[1], match[2], match[3], match[5] ?? 0].map(Number);
  if (![major, minor, patch, number].every(Number.isSafeInteger)) throw new Error('版本号无效。');
  return { major, minor, patch, stage: match[4] ?? 'stable', number };
}

export function compareVersions(left, right) {
  const a = parseVersion(left), b = parseVersion(right);
  const parts = [a.major - b.major, a.minor - b.minor, a.patch - b.patch,
    stages.indexOf(a.stage) - stages.indexOf(b.stage), a.number - b.number];
  return Math.sign(parts.find(value => value !== 0) ?? 0);
}

export function nextVersion(current, change = 'patch', requestedStage) {
  let { major, minor, patch, stage } = parseVersion(current);
  const nextStage = requestedStage ?? stage;
  if (!stages.includes(nextStage)) throw new Error('预览阶段须为 alpha、beta、rc 或 stable。');
  switch (change) {
    case 'patch': patch++; break;
    case 'minor': minor++; patch = 0; break;
    case 'major': major++; minor = 0; patch = 0; break;
    case 'promote':
      if (stages.indexOf(nextStage) <= stages.indexOf(stage)) throw new Error('必须选择更后的发布阶段。');
      break;
    default: throw new Error('升版类型须为 patch、minor、major 或 promote。');
  }
  const result = `${major}.${minor}.${patch}${nextStage === 'stable' ? '' : `-${nextStage}.1`}`;
  parseVersion(result);
  return result;
}
