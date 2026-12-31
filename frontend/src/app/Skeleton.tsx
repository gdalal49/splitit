export function Skeleton({ label = 'Loading…', lines = 3 }: { label?: string; lines?: number }) {
  return (
    <div className="skeleton-stack" role="status" aria-busy="true" aria-label={label}>
      <span className="sr-only">{label}</span>
      {Array.from({ length: lines }, (_, index) => (
        <span
          key={index}
          className="skeleton-line"
          aria-hidden="true"
          style={{ width: index === lines - 1 && lines > 1 ? '62%' : index % 2 === 1 ? '88%' : '100%' }}
        />
      ))}
    </div>
  );
}

export function SkeletonRows({ label = 'Loading…', count = 3 }: { label?: string; count?: number }) {
  return (
    <div className="skeleton-rows" role="status" aria-busy="true" aria-label={label}>
      <span className="sr-only">{label}</span>
      {Array.from({ length: count }, (_, index) => (
        <div key={index} className="skeleton-row" aria-hidden="true">
          <span className="skeleton-avatar" />
          <div className="skeleton-row-text">
            <span className="skeleton-line" style={{ width: index % 2 === 0 ? '48%' : '62%' }} />
            <span className="skeleton-line skeleton-line-sm" style={{ width: index % 2 === 0 ? '32%' : '40%' }} />
          </div>
          <span className="skeleton-pill" />
        </div>
      ))}
    </div>
  );
}
