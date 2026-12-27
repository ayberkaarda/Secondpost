import { VueQueryPlugin } from '@tanstack/vue-query';
import { createApp } from 'vue';
import { startClock } from './api/connection';
import { createQueryClient } from './api/queries';
import App from './app/App.vue';
import { createConsoleRouter } from './app/router';
import './styles/fonts.css';
import './styles/base.css';
import './styles/pieces.css';

/** Texts would change their width when the fonts arrive later. But nobody should wait long for them. */
const fonts = Promise.all(
  ['16px "Cabin Variable"', '16px "Overpass Mono Variable"'].map((font) => document.fonts.load(font)),
).catch(() => undefined);
await Promise.race([fonts, new Promise((resolve) => setTimeout(resolve, 1000))]);

startClock();
createApp(App)
  .use(createConsoleRouter())
  .use(VueQueryPlugin, { queryClient: createQueryClient() })
  .mount('#app');
