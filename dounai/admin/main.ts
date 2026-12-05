import { createApp } from 'vue';
import '../src/styles/tokens.css';
import '../src/styles/base.css';
import '../src/styles/components.css';
import '../src/styles/markdown.css';
import AppShell from './AppShell.vue';
import { bootstrap } from './store';
import './styles/admin.css';
import './styles/highlight.css';

const demo = import.meta.env.DEV && new URLSearchParams(location.search).has('demo');
if (demo) {
  void import('./dev-demo').then(({ installDemo }) => {
    installDemo();
    createApp(AppShell).mount('#app');
  });
} else {
  createApp(AppShell).mount('#app');
  void bootstrap();
}
