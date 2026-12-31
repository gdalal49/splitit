import { WorkspaceIcon } from './WorkspaceIcon';

export function LedgerMark({ name, groupId }: { name: string; groupId?: string }) {
  const words = (name.split('·').at(-1)?.trim() || name.trim()).split(/\s+/);
  const initials = words.slice(0, 2).map((word) => Array.from(word)[0] ?? '').join('').toLocaleUpperCase();
  const tint = groupId ? Array.from(groupId).reduce((hash, char) => (hash * 31 + char.charCodeAt(0)) >>> 0, 0) % 4 : undefined;
  return <span className="ledger-mark" data-tint={tint} aria-hidden="true">{groupId ? <WorkspaceIcon name={(['sun', 'groups', 'home', 'receipt'] as const)[tint ?? 0] ?? 'sun'} /> : initials || '•'}</span>;
}
