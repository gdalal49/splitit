const paths = {
  edit: 'm4 16-1 5 5-1L20 8l-4-4z M14 6l4 4',
  signOut: 'M10 4H5v16h5m4-12 4 4-4 4m-5-4h12',
  install: 'M12 3v12m-4-4 4 4 4-4M4 15v5h16v-5',
  more: 'M5 12h.01M12 12h.01M19 12h.01',
  home: 'm3 10 9-7 9 7v10a1 1 0 0 1-1 1h-5v-7H9v7H4a1 1 0 0 1-1-1z',
  groups: 'M3 6h6l2 2h10v11H3z M3 8V6',
  friends: 'M16 21v-2a4 4 0 0 0-4-4H7a4 4 0 0 0-4 4v2 M17 15a4 4 0 0 1 4 4v2 M13 7a3.5 3.5 0 1 1-7 0 3.5 3.5 0 0 1 7 0z M16 4a3.5 3.5 0 0 1 0 7',
  activity: 'M3 12h4l3-6 4 12 3-6h4',
  inbox: 'M3 13 6 5h12l3 8v6H3z M3 13h5l2 3h4l2-3h5',
  receipt: 'M5 3l3 2 4-2 4 2 3-2v18l-3-2-4 2-4-2-3 2z M9 9h6m-6 5h6',
  plus: 'M12 5v14M5 12h14',
  next: 'm9 6 6 6-6 6',
  arrow: 'M4 12h15m-6-6 6 6-6 6',
  sun: 'M12 2v2m0 16v2M2 12h2m16 0h2M5 5l1.5 1.5m11 11L19 19M5 19l1.5-1.5m11-11L19 5M16 12a4 4 0 1 1-8 0 4 4 0 0 1 8 0z',
  check: 'm5 12 4 4L19 6',
  clock: 'M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0zM12 7v5l3 2',
  close: 'm6 6 12 12M6 18 18 6',
  chevronDown: 'm6 9 6 6 6-6',
};

export function WorkspaceIcon({ name }: { name: keyof typeof paths }) {
  return <svg aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor"
    strokeWidth="1.65" strokeLinecap="round" strokeLinejoin="round" className="workspace-icon"><path d={paths[name]} /></svg>;
}
