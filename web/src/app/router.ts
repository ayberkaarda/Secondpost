import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router';
import DeliveryPage from '../delivery/DeliveryPage.vue';
import EndpointPage from '../endpoint/EndpointPage.vue';
import OverviewPage from '../overview/OverviewPage.vue';
import { key } from '../session';
import SignInPage from '../sign-in/SignInPage.vue';
import NoSuchPage from './NoSuchPage.vue';

const SIGN_IN = '/sign-in';

const routes: RouteRecordRaw[] = [
  { path: '/', component: OverviewPage, meta: { title: 'Endpoints and delivery log' } },
  { path: '/deliveries/:id', component: DeliveryPage, props: true, meta: { title: 'Delivery' } },
  { path: '/endpoints/:id', component: EndpointPage, props: true, meta: { title: 'Endpoint' } },
  { path: SIGN_IN, component: SignInPage, meta: { title: 'Sign in' } },
  { path: '/:path(.*)*', component: NoSuchPage, meta: { title: 'No such page' } },
];

export function createConsoleRouter() {
  const router = createRouter({
    history: createWebHistory(),
    routes,
    // What replaces it is still an experiment.
    // eslint-disable-next-line @typescript-eslint/no-deprecated
    scrollBehavior: (to, from, saved) => (to.path === from.path ? false : (saved ?? { top: 0 })),
  });
  router.beforeEach((to) => {
    if (to.path === SIGN_IN) return key.value === null || '/';
    return key.value !== null || { path: SIGN_IN, query: to.path === '/' ? {} : { to: to.fullPath } };
  });
  router.afterEach((to) => {
    document.title = `${String(to.meta['title'])} - Secondpost`;
  });
  return router;
}
