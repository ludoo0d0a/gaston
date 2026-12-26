/**
 * Tiny IIFE source for <head> — keep in sync with theme.js defaults.
 * Copied inline into HTML (no module) so theme applies before first paint.
 */
export const THEME_BOOT_INLINE = `(function(){try{var k="gaston-theme",v=localStorage.getItem(k);if(v!=="light"&&v!=="system"&&v!=="dark")v="dark";var r=v==="light"?"light":v==="system"?(matchMedia("(prefers-color-scheme: dark)").matches?"dark":"light"):"dark";document.documentElement.setAttribute("data-theme",r);document.documentElement.style.colorScheme=r;}catch(e){document.documentElement.setAttribute("data-theme","dark");document.documentElement.style.colorScheme="dark";}})();`;
