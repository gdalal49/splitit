const connectionStatus = document.getElementById('connection-status');
const retry = document.querySelector('.retry');

retry.addEventListener('click', (event) => {
  event.preventDefault();
  if (navigator.onLine) location.reload();
  else connectionStatus.textContent = 'Still offline. Check your connection and try again.';
});
window.addEventListener('online', () => {
  connectionStatus.textContent = 'You’re back online. Choose Try again to reopen the app.';
});
