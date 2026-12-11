// Posts or updates a single PR comment summarising CI job results.
// Invoked by ci.yml via actions/github-script (keeps JS out of YAML).
const needs = JSON.parse(process.env.NEEDS_JSON || '{}');

function icon(r) {
  if (r === 'success') return '✅';
  if (r === 'skipped') return '⏭️';
  if (r === 'cancelled') return '🚫';
  return '❌';
}

const rows = [
  ['Tests, coverage gate (JaCoCo), metrics conformance, end-to-end on the built image', 'validate-test'],
  ['Checkstyle, SpotBugs, licence allowlist, Helm manifests', 'validate-quality'],
  ['OWASP Dependency-Check (CVSS 7 or higher blocks)', 'validate-dependencies'],
  ['Image: Trivy (HIGH and CRITICAL block), SBOM, span conformance', 'validate-image'],
];

const table = rows
  .map(function (row) {
    const label = row[0];
    const key = row[1];
    const r = needs[key]?.result || 'skipped';
    const value = '`' + r + '`';
    return '| ' + icon(r) + ' | ' + label + ' | ' + value + ' |';
  })
  .join('\n');

const allPassed = rows.every(function (row) {
  return needs[row[1]]?.result === 'success';
});
const headline = allPassed
  ? '✅ All checks passed — ready to merge'
  : '❌ Some checks failed';

const marker = '<!-- ci-pr-summary -->';
const body = [
  marker,
  '## ' + headline,
  '',
  '| | Check | Result |',
  '|---|---|---|',
  table,
  '',
  '🔎 A skipped dependency scan means a pull request from a fork (no secrets); the nightly run covers it',
  '🔍 [Security tab](https://github.com/' +
    context.repo.owner +
    '/' +
    context.repo.repo +
    '/security)',
].join('\n');

const { data: comments } = await github.rest.issues.listComments({
  ...context.repo,
  issue_number: context.issue.number,
});
const existing = comments.find(function (c) {
  return c.body?.startsWith(marker);
});

if (existing) {
  await github.rest.issues.updateComment({
    ...context.repo,
    comment_id: existing.id,
    body,
  });
} else {
  await github.rest.issues.createComment({
    ...context.repo,
    issue_number: context.issue.number,
    body,
  });
}
