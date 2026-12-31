import { useId, useMemo, useRef, useState } from 'react';
import type { KeyboardEvent } from 'react';
import { WorkspaceIcon } from '../../app/WorkspaceIcon';
import { fieldClass } from '../collaboration/workspace';
import type { SelectOption } from './locale-defaults';

type SearchableSelectProps = {
  label: string;
  value: string;
  options: SelectOption[];
  onChange: (value: string) => void;
  required?: boolean;
  placeholder?: string;
  describedBy?: string;
  autoCapitalize?: 'none' | 'characters';
  normalizeQuery?: (raw: string) => string;
  maxResults?: number;
};

export function SearchableSelect({
  label,
  value,
  options,
  onChange,
  required = false,
  placeholder,
  describedBy,
  autoCapitalize,
  normalizeQuery,
  maxResults = 60,
}: SearchableSelectProps) {
  const inputId = useId();
  const listboxId = useId();
  const containerRef = useRef<HTMLDivElement>(null);
  const [open, setOpen] = useState(false);
  const [query, setQuery] = useState<string | null>(null);
  const [activeIndex, setActiveIndex] = useState(0);

  const displayText = query ?? value;

  const filtered = useMemo(() => {
    const trimmed = (query ?? '').trim().toLowerCase();
    const matches = trimmed
      ? options.filter((option) => option.searchText.includes(trimmed))
      : options;
    return matches.slice(0, maxResults);
  }, [options, query, maxResults]);

  function openMenu() {
    setOpen(true);
    setActiveIndex(0);
  }

  function closeMenu() {
    setOpen(false);
    setQuery(null);
  }

  function selectOption(option: SelectOption) {
    onChange(option.value);
    closeMenu();
  }

  function handleInputChange(raw: string) {
    const next = normalizeQuery ? normalizeQuery(raw) : raw;
    setQuery(next);
    setOpen(true);
    setActiveIndex(0);

    const exact = options.find((option) => option.value.toLowerCase() === next.trim().toLowerCase());
    if (exact) {
      onChange(exact.value);
    } else if (!required && next.trim() === '') {
      onChange('');
    }
  }

  function handleKeyDown(event: KeyboardEvent<HTMLInputElement>) {
    if (event.key === 'ArrowDown') {
      event.preventDefault();
      if (!open) {
        openMenu();
        return;
      }
      setActiveIndex((index) => Math.min(index + 1, Math.max(0, filtered.length - 1)));
    } else if (event.key === 'ArrowUp') {
      event.preventDefault();
      setActiveIndex((index) => Math.max(0, index - 1));
    } else if (event.key === 'Enter' && open) {
      const picked = filtered[activeIndex];
      if (picked) {
        event.preventDefault();
        selectOption(picked);
      }
    } else if (event.key === 'Escape' && open) {
      event.preventDefault();
      closeMenu();
    }
  }

  const activeOption = open && filtered[activeIndex] ? `${listboxId}-${activeIndex}` : undefined;

  return (
    <div
      ref={containerRef}
      className="searchable-select"
      onBlur={(event) => {
        if (!containerRef.current?.contains(event.relatedTarget as Node | null)) {
          closeMenu();
        }
      }}
    >
      <label className="block font-medium" htmlFor={inputId}>{label}</label>
      <div className="searchable-select-control">
        <input
          id={inputId}
          className={`${fieldClass} searchable-select-input`}
          type="text"
          role="combobox"
          aria-expanded={open}
          aria-controls={listboxId}
          aria-autocomplete="list"
          aria-activedescendant={activeOption}
          aria-describedby={describedBy}
          required={required}
          placeholder={placeholder}
          autoComplete="off"
          autoCapitalize={autoCapitalize}
          spellCheck={false}
          value={displayText}
          onFocus={() => openMenu()}
          onChange={(event) => handleInputChange(event.target.value)}
          onKeyDown={handleKeyDown}
        />
        <button
          type="button"
          className="searchable-select-toggle"
          tabIndex={-1}
          aria-label={`Toggle ${label.toLowerCase()} options`}
          onMouseDown={(event) => event.preventDefault()}
          onClick={() => {
            if (open) closeMenu();
            else openMenu();
          }}
        >
          <WorkspaceIcon name="chevronDown" />
        </button>
      </div>
      {open && (
        <ul id={listboxId} role="listbox" aria-label={label} className="searchable-select-menu">
          {filtered.length === 0 ? (
            <li className="searchable-select-empty" role="presentation">No matches found.</li>
          ) : (
            filtered.map((option, index) => {
              const selected = option.value === value;
              const active = index === activeIndex;
              return (
                <li
                  key={option.value}
                  id={`${listboxId}-${index}`}
                  role="option"
                  aria-selected={selected}
                  className={`searchable-select-option${active ? ' is-active' : ''}${selected ? ' is-selected' : ''}`}
                  onMouseDown={(event) => event.preventDefault()}
                  onMouseEnter={() => setActiveIndex(index)}
                  onClick={() => selectOption(option)}
                >
                  {option.label}
                </li>
              );
            })
          )}
        </ul>
      )}
    </div>
  );
}
