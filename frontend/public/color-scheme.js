// Applies the saved light/dark choice before React renders, so there is no flash.
// A separate file, not an inline script: the backend's Content-Security-Policy (default-src 'self') blocks inline scripts.
try {
  var scheme = localStorage.getItem('maney.color-scheme');
  if (scheme !== 'light' && scheme !== 'dark') {
    scheme = window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
  }
  document.documentElement.setAttribute('data-mantine-color-scheme', scheme);
} catch {
  // Storage unavailable: Mantine falls back to the system preference.
}
