import { createApp } from 'vue';
import App from './App.vue';
import { initConversations } from './store';
import './style.css';

// 先恢复本地会话（含 IndexedDB 里的图片），再挂载，避免空列表闪一下
void initConversations().finally(() => {
  createApp(App).mount('#app');
});
