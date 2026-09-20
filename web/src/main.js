import {
	createSSRApp
} from "vue";
import * as Pinia from 'pinia';
import App from "./App.vue";
import "./static/iconfont/iconfont.css";
import "./static/styles/theme.css";
export function createApp() {
	const app = createSSRApp(App);
	app.use(Pinia.createPinia());
	if (import.meta.env.PROD && typeof window !== 'undefined' && 'serviceWorker' in navigator && (
		location.protocol === 'https:' || location.hostname === 'localhost' || location.hostname === '127.0.0.1')) {
		navigator.serviceWorker.register('/sw.js').catch(() => {
			console.warn('[PWA] Service Worker 注册失败，离线能力不可用');
		});
	}
	return {
		app,
		Pinia,
	};
}