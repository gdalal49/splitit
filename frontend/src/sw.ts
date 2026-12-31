/// <reference lib="webworker" />

import { cleanupOutdatedCaches, matchPrecache, precacheAndRoute } from 'workbox-precaching';

declare const self: ServiceWorkerGlobalScope & {
  __WB_MANIFEST: Array<{ url: string; revision: string | null }>;
};

precacheAndRoute(self.__WB_MANIFEST, { cleanURLs: false, directoryIndex: '' });
cleanupOutdatedCaches();

self.addEventListener('install', (event) => event.waitUntil(self.skipWaiting()));
self.addEventListener('activate', (event) => event.waitUntil(self.clients.claim()));

const appRoute = /^\/(?:$|(?:groups|friends|profile|setup|invitations|activity|notifications|notification-preferences|guest-settlement)(?:\/|$))/;

self.addEventListener('fetch', (event) => {
  const request = event.request;
  if (request.mode !== 'navigate' || request.method !== 'GET') return;
  const url = new URL(request.url);
  if (url.origin !== self.location.origin || !appRoute.test(url.pathname)) return;

  // Only build-time static files enter Cache Storage. Authenticated requests and navigations go to the network.
  event.respondWith(fetch(request, { cache: 'no-store' }).catch(async () =>
    await matchPrecache('/offline.html') ?? Response.error()));
});

self.addEventListener('push', (event) => {
  event.waitUntil(self.registration.showNotification('SplitIt', {
    body: 'You have new activity. Open the app to view it.',
    tag: 'new-activity',
  }));
});

self.addEventListener('notificationclick', (event) => {
  event.notification.close();
  event.waitUntil(self.clients.openWindow('/notifications'));
});
