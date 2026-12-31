function formatLocalDate(date: Date) {
  return [date.getFullYear(), date.getMonth() + 1, date.getDate()]
    .map((value) => String(value).padStart(2, '0'))
    .join('-');
}

export function dateToday() {
  return formatLocalDate(new Date());
}

export function dateYesterday() {
  const date = new Date();
  date.setDate(date.getDate() - 1);
  return formatLocalDate(date);
}
