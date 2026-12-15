/*
 * Runs inside the service worker (workbox.importScripts in vite.config.ts). When the user shares a file to the
 * installed app, Android posts it to /share-target: keep it on the device and open the bank import, which reads it
 * (src/utils/sharedFile.ts, same cache and key). The file is not sent to the server until the user uploads it.
 */
const SHARE_PATH = '/share-target';
const SHARE_CACHE = 'maney-shared-file';
const SHARE_KEY = '/shared-file';

async function receiveShare(request) {
    let outcome = 'failed';
    try {
        const form = await request.formData();
        const file = form.getAll('file').find(entry => typeof entry !== 'string' && entry.size > 0);
        if (file) {
            const cache = await caches.open(SHARE_CACHE);
            await cache.put(
                SHARE_KEY,
                new Response(file, {
                    headers: { 'X-File-Name': encodeURIComponent(file.name || ''), 'X-Received-At': String(Date.now()) },
                }),
            );
            outcome = 'file';
        }
    } catch {
        // Unreadable or no space left: the page says so and the file can be picked by hand.
    }
    return Response.redirect(`/bank-import?shared=${outcome}`, 303);
}

self.addEventListener('fetch', event => {
    const url = new URL(event.request.url);
    if (event.request.method === 'POST' && url.origin === self.location.origin && url.pathname === SHARE_PATH) {
        event.respondWith(receiveShare(event.request));
    }
});
