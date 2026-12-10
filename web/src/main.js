import {
	createSSRApp
} from "vue";
import * as Pinia from 'pinia';
import App from "./App.vue";
import "./static/iconfont/iconfont.css";
import "./static/styles/theme.css";
// 外置 symbol 集随应用启动即发起（R1）：不等首个图标组件 mounted；加载期间沿用内联 gengduo 兜底
import "./assets/iconfont/symbol-loader";

// H5-only, local opt-in visual touch adapter for existing uni-text controls.
// It only toggles the shared bl-press-touch class; it never emits tap/click,
// never prevents default and never stops propagation.
const blPressTextDirective = {
	mounted(el) {
		// #ifdef H5
		if (!el || typeof el.addEventListener !== 'function') return;
		const state = { active: false, x: 0, y: 0 };
		const clear = () => {
			if (!state.active) return;
			state.active = false;
			el.classList.remove('bl-press-touch');
		};
		const onStart = (e) => {
			if (e.touches && e.touches.length !== 1) return;
			const t = e.touches && e.touches[0];
			if (!t) return;
			state.active = true;
			state.x = t.clientX;
			state.y = t.clientY;
			el.classList.add('bl-press-touch');
		};
		const onMove = (e) => {
			if (!state.active) return;
			const t = e.touches && e.touches[0];
			if (!t) return;
			if (Math.abs(t.clientX - state.x) > 10 || Math.abs(t.clientY - state.y) > 10) clear();
		};
		const onEnd = () => clear();
		el.__blPressText = { onStart, onMove, onEnd, clear };
		el.addEventListener('touchstart', onStart, { passive: true });
		el.addEventListener('touchmove', onMove, { passive: true });
		el.addEventListener('touchend', onEnd, { passive: true });
		el.addEventListener('touchcancel', onEnd, { passive: true });
		// #endif
	},
	unmounted(el) {
		// #ifdef H5
		const state = el && el.__blPressText;
		if (!state) return;
		el.removeEventListener('touchstart', state.onStart);
		el.removeEventListener('touchmove', state.onMove);
		el.removeEventListener('touchend', state.onEnd);
		el.removeEventListener('touchcancel', state.onEnd);
		state.clear();
		delete el.__blPressText;
		// #endif
	}
};

export function createApp() {
	const app = createSSRApp(App);
	app.use(Pinia.createPinia());
	app.directive('bl-press-text', blPressTextDirective);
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