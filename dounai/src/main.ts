import { createApp } from 'vue';
import App from './App.vue';
import { initConversations, selectConversation } from './store';
import './styles/tokens.css';
import './styles/base.css';
import './styles/components.css';
import './styles/markdown.css';
import './styles/chat.css';

const demo = import.meta.env.DEV && new URLSearchParams(location.search).has('demo');
if (demo) {
  void import('./dev-demo').then(({ installChatDemo }) => {
    installChatDemo();
    createApp(App).mount('#app');
    void initConversations().then(() => void selectConversation('demo-chat'));
  });
} else {
  createApp(App).mount('#app');
  // 先挂壳再拉数据：壳里的骨架承接等待，避免首屏空白
  void initConversations();
}
