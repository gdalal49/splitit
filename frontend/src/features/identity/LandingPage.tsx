import { useMemo, useState } from 'react';
import { WorkspaceIcon } from '../../app/WorkspaceIcon';
import { actionClass } from '../collaboration/workspace';

type PreviewMode = 'EQUAL' | 'EXACT' | 'PERCENTAGE';

const SAMPLE_PEOPLE = [
  { id: 'asha', name: 'Asha', initials: 'AS', exact: 900, pct: 50 },
  { id: 'ben', name: 'Ben', initials: 'BE', exact: 540, pct: 30 },
  { id: 'maya', name: 'Maya', initials: 'MA', exact: 360, pct: 20 },
] as const;

const SAMPLE_TOTAL = 1800;

function formatInr(minor: number) {
  return (minor / 100).toLocaleString('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
}

export function LandingPage({ onOpenAuth }: { onOpenAuth: (mode: 'login' | 'register') => void }) {
  const [mode, setMode] = useState<PreviewMode>('EQUAL');
  const [included, setIncluded] = useState<string[]>(['asha', 'ben', 'maya']);

  const activePeople = useMemo(
    () => SAMPLE_PEOPLE.filter((person) => included.includes(person.id)),
    [included],
  );

  const previewRows = useMemo(() => {
    const count = activePeople.length;
    if (count === 0) return [];
    if (mode === 'EQUAL') {
      const base = Math.floor((SAMPLE_TOTAL * 100) / count);
      let remainder = SAMPLE_TOTAL * 100 - base * count;
      return activePeople.map((person) => {
        const extra = remainder > 0 ? 1 : 0;
        remainder -= extra;
        return { ...person, minor: base + extra, pct: (base + extra) / SAMPLE_TOTAL };
      });
    }
    if (mode === 'EXACT') {
      const sum = activePeople.reduce((acc, person) => acc + person.exact, 0);
      return activePeople.map((person) => {
        const scaled = sum > 0 ? Math.round((person.exact / sum) * SAMPLE_TOTAL * 100) : 0;
        return { ...person, minor: scaled, pct: scaled / SAMPLE_TOTAL };
      });
    }
    const pctSum = activePeople.reduce((acc, person) => acc + person.pct, 0);
    return activePeople.map((person) => {
      const scaled = pctSum > 0 ? Math.round((person.pct / pctSum) * SAMPLE_TOTAL * 100) : 0;
      return { ...person, minor: scaled, pct: scaled / SAMPLE_TOTAL };
    });
  }, [activePeople, mode]);

  function togglePerson(id: string) {
    setIncluded((current) => {
      if (current.includes(id)) {
        return current.length > 1 ? current.filter((item) => item !== id) : current;
      }
      return [...current, id];
    });
  }

  return (
    <div className="landing">
      <section className="landing-hero" aria-labelledby="landing-hero-title">
        <div className="landing-hero-copy">
          <h2 id="landing-hero-title" className="landing-headline">
            Shared expenses, settled with clarity.
          </h2>
          <p className="landing-subhead">
            Split trips, household bills, and everyday costs with friends and groups. Every ledger keeps its own currency, exact balances, and confirmed settlement history.
          </p>
          <div className="landing-hero-actions">
            <button
              type="button"
              className={`${actionClass} primary-action landing-cta-primary`}
              onClick={() => onOpenAuth('register')}
            >
              Get started
            </button>
            <button
              type="button"
              className="landing-cta-secondary"
              onClick={() => onOpenAuth('login')}
            >
              Sign in
            </button>
          </div>
          <p className="landing-footnote">Free to use in any browser. Installable on phone, tablet, or desktop.</p>
        </div>

        <div className="landing-demo" aria-label="Interactive split example">
          <div className="landing-demo-top">
            <div>
              <strong>Dinner after the train</strong>
              <small>Goa weekend · Paid by Asha</small>
            </div>
            <span className="landing-demo-total">INR 1,800.00</span>
          </div>

          <div className="landing-demo-controls">
            <div className="expense-segmented" role="group" aria-label="Example split method">
              {([
                ['EQUAL', 'Equal'],
                ['EXACT', 'Exact'],
                ['PERCENTAGE', '%'],
              ] as const).map(([key, label]) => (
                <button
                  key={key}
                  type="button"
                  aria-pressed={mode === key}
                  onClick={() => setMode(key)}
                >
                  {label}
                </button>
              ))}
            </div>
            <div className="landing-demo-people" role="group" aria-label="Toggle people in split">
              {SAMPLE_PEOPLE.map((person) => {
                const active = included.includes(person.id);
                return (
                  <button
                    key={person.id}
                    type="button"
                    className={`landing-person-pill${active ? ' is-selected' : ''}`}
                    aria-pressed={active}
                    onClick={() => togglePerson(person.id)}
                  >
                    <span className="expense-chip-avatar" data-initials={person.initials} aria-hidden="true" />
                    {person.name}
                  </button>
                );
              })}
            </div>
          </div>

          <ul className="landing-demo-bars">
            {previewRows.map((row, index) => (
              <li key={row.id} className="landing-demo-row">
                <div className="expense-bar-head">
                  <span>{row.name}</span>
                  <span className="record-amount">INR {formatInr(row.minor)}</span>
                </div>
                <div className="expense-bar-track" aria-hidden="true">
                  <span
                    className="expense-bar-fill"
                    data-tone={index % 4}
                    style={{ width: `${Math.min(100, Math.max(4, row.pct))}%` }}
                  />
                </div>
              </li>
            ))}
          </ul>

          <div className="landing-demo-foot">
            <span>Asha’s balance</span>
            <strong className="landing-demo-owed">
              Others owe INR {formatInr(SAMPLE_TOTAL * 100 - (previewRows.find((r) => r.id === 'asha')?.minor ?? 0))}
            </strong>
          </div>
        </div>
      </section>

      <section className="landing-section" aria-labelledby="landing-features-title">
        <header className="landing-section-head">
          <h2 id="landing-features-title" className="landing-section-title">Built for how groups actually split bills</h2>
          <p>No spreadsheets or guessing who paid for what. Every calculation stays exact and transparent.</p>
        </header>

        <div className="landing-feature-rows">
          <article className="landing-feature-row">
            <div className="landing-feature-copy">
              <span className="landing-feature-icon" aria-hidden="true"><WorkspaceIcon name="receipt" /></span>
              <h3>Flexible splits and multiple payers</h3>
              <p>Split equally, by exact amounts, or by percentage. Handle expenses paid by more than one person, include only selected members, or record an expense on someone else’s behalf.</p>
            </div>
            <div className="landing-feature-sample" aria-hidden="true">
              <div className="landing-mini-kv"><span>Equal split</span><strong>INR 600.00 each</strong></div>
              <div className="landing-mini-kv"><span>Multiple payers</span><strong>Asha &amp; Ben</strong></div>
              <div className="landing-mini-kv"><span>Categories &amp; notes</span><strong>Food, Lodging, Transport</strong></div>
            </div>
          </article>

          <article className="landing-feature-row landing-feature-reverse">
            <div className="landing-feature-copy">
              <span className="landing-feature-icon" aria-hidden="true"><WorkspaceIcon name="groups" /></span>
              <h3>Groups, direct ledgers, and guests</h3>
              <p>Create groups for trips or roommates, or track one-to-one expenses with friends. Add name-only guests right away and share a private claim link whenever they join.</p>
            </div>
            <div className="landing-feature-sample" aria-hidden="true">
              <div className="landing-mini-ledger">
                <span className="ledger-mark" data-tint="0">GW</span>
                <span><strong>Goa weekend</strong><small>4 members · INR</small></span>
                <span className="landing-mini-owed">+INR 1,240</span>
              </div>
              <div className="landing-mini-ledger">
                <span className="ledger-mark" data-tint="2">AP</span>
                <span><strong>Apartment 4B</strong><small>3 members · USD</small></span>
                <span className="landing-mini-owe">−USD 85.00</span>
              </div>
            </div>
          </article>

          <article className="landing-feature-row">
            <div className="landing-feature-copy">
              <span className="landing-feature-icon" aria-hidden="true"><WorkspaceIcon name="check" /></span>
              <h3>Multi-currency with exact conversion</h3>
              <p>Keep each ledger in its own base currency while logging foreign-currency bills and payments. Review historical reference rates, enter a custom rate, or record the actual converted amount before saving.</p>
            </div>
            <div className="landing-feature-sample" aria-hidden="true">
              <div className="landing-mini-kv"><span>Original bill</span><strong>EUR 42.50</strong></div>
              <div className="landing-mini-kv"><span>Group base currency</span><strong>INR 3,867.50</strong></div>
              <div className="landing-mini-kv"><span>Rounding</span><strong>Exact minor units</strong></div>
            </div>
          </article>

          <article className="landing-feature-row landing-feature-reverse">
            <div className="landing-feature-copy">
              <span className="landing-feature-icon" aria-hidden="true"><WorkspaceIcon name="clock" /></span>
              <h3>Confirmed settlements and clear history</h3>
              <p>Record external payments via UPI, bank transfer, cash, or card. Balances update only after confirmation, with support for partial payments, guest receipt links, reversals, and an audited activity feed.</p>
            </div>
            <div className="landing-feature-sample" aria-hidden="true">
              <div className="landing-mini-timeline">
                <div><span className="status-tag" data-state="PENDING">Pending confirmation</span><strong>Ben → Asha · INR 600.00</strong></div>
                <div><span className="status-tag" data-state="CONFIRMED">Confirmed</span><strong>Maya → Asha · INR 450.00</strong></div>
              </div>
            </div>
          </article>
        </div>
      </section>

      <section className="landing-steps" aria-labelledby="landing-steps-title">
        <h2 id="landing-steps-title" className="landing-section-title">How it works</h2>
        <ol className="landing-step-list">
          <li>
            <span className="landing-step-num" aria-hidden="true">1</span>
            <h3>Start a group or friend ledger</h3>
            <p>Sign in with Google or email, pick your currency and time zone, and invite friends or add guests.</p>
          </li>
          <li>
            <span className="landing-step-num" aria-hidden="true">2</span>
            <h3>Add expenses as they happen</h3>
            <p>Log amounts in any currency and preview everyone’s exact share before saving.</p>
          </li>
          <li>
            <span className="landing-step-num" aria-hidden="true">3</span>
            <h3>Settle up with confirmation</h3>
            <p>Toggle payment simplification per group, record external payments, and confirm receipts together.</p>
          </li>
        </ol>
      </section>

      <section className="landing-bottom-cta" aria-labelledby="landing-cta-title">
        <div>
          <h2 id="landing-cta-title" className="landing-section-title">Ready to keep shared costs straightforward?</h2>
          <p>Create a free account with Google or your email address. Optional Web Push alerts keep everyone in sync.</p>
        </div>
        <div className="landing-hero-actions">
          <button
            type="button"
            className={`${actionClass} primary-action landing-cta-primary`}
            onClick={() => onOpenAuth('register')}
          >
            Create account
          </button>
        </div>
      </section>
    </div>
  );
}
