
// --- Android app bridge (appended by extension/android-source-loader.cjs) ---
// The app's page tool row toggles the reader and highlighter through a native
// port ("webclipper") and shows their state. Messages from the app:
//   { action: "getState" | "toggleReader" | "toggleHighlighter" }
//   { action: "setReader", enabled: boolean }
//   { action: "getFavicon", host: string }
//   { action: "importSettings", json: string }  (an "Export all settings" file)
//   { action: "exportSettings" }
// Replies and pushes: { type: "state", reader: boolean, highlighter: boolean }
//   and { type: "favicon", host: string, iconUrl: string | null }
//   and { type: "settingsImported", ok: boolean, error?: string }
//   and { type: "settingsExport", json: string | null }
//   and { type: "settingsChanged", json: string }  (changed in the app's clipper)
import { compressToUTF16, decompressFromUTF16 } from 'lz-string';
let androidPort: any = null;
let androidRetryDelay = 500;

async function androidActiveTabId(): Promise<number | undefined> {
	const tabs = await browser.tabs.query({ active: true, currentWindow: true });
	let tab: any = tabs[0];
	if (!tab?.id) {
		const all = await browser.tabs.query({ active: true });
		tab = all.find((t: any) => t.id && t.url && !t.url.startsWith('moz-extension://')) || all[0];
	}
	return tab?.id;
}

async function androidReaderActive(tabId: number): Promise<boolean> {
	try {
		const tab = await browser.tabs.get(tabId);
		if (isReaderPageUrl(tab.url)) {
			return true;
		}
	} catch {}
	try {
		const response = await browser.tabs.sendMessage(tabId, { action: 'getReaderModeState' }) as { isActive?: boolean };
		return !!response?.isActive;
	} catch {
		return false;
	}
}

async function androidPostState(): Promise<void> {
	if (!androidPort) return;
	const tabId = await androidActiveTabId();
	const state = tabId
		? { type: 'state', reader: await androidReaderActive(tabId), highlighter: getHighlighterModeForTab(tabId) }
		: { type: 'state', reader: false, highlighter: false };
	try {
		androidPort.postMessage(state);
	} catch {}
}

// Leaving the reader reloads the page, and the page turns the highlighter off
// as it unloads. Tabs listed here get it back once the reload has finished.
const androidRestoreHighlighter = new Map<number, number>();

async function androidEnableHighlighter(tabId: number): Promise<void> {
	// The content script may not answer the moment the page completes.
	for (let attempt = 0; attempt < 6; attempt++) {
		try {
			highlighterModeState[tabId] = true;
			await browser.tabs.sendMessage(tabId, { action: 'setHighlighterMode', isActive: true });
			debouncedUpdateContextMenu(tabId);
			androidPostState();
			return;
		} catch {
			highlighterModeState[tabId] = false;
			await new Promise(resolve => setTimeout(resolve, 300));
		}
	}
	androidPostState();
}

browser.tabs.onUpdated.addListener((tabId: number, changeInfo: any) => {
	if (changeInfo.status !== 'complete') return;
	const since = androidRestoreHighlighter.get(tabId);
	if (since === undefined) return;
	androidRestoreHighlighter.delete(tabId);
	// Only for the reload that leaving the reader causes, not a later page.
	if (Date.now() - since < 15000) {
		androidEnableHighlighter(tabId);
	}
});

async function androidToggleReader(tabId: number): Promise<void> {
	if (getHighlighterModeForTab(tabId) && await androidReaderActive(tabId)) {
		androidRestoreHighlighter.set(tabId, Date.now());
	}
	if (await exitReaderPageIfNeeded(tabId)) return;
	await injectReaderScript(tabId);
	try {
		const response = await browser.tabs.sendMessage(tabId, { action: 'toggleReaderMode' }) as { success?: boolean; isActive?: boolean };
		if (response?.success) {
			readerModeState[tabId] = response.isActive ?? false;
		}
	} catch {
		// Turning the reader off reloads the page before it can answer.
	}
}

// The page's best bitmap icon link (largest declared size; SVG skipped,
// since the app's decoder can't read it). null when the page declares none.
async function androidFaviconUrl(tabId: number): Promise<string | null> {
	try {
		const results = await browser.scripting.executeScript({
			target: { tabId },
			func: () => {
				const links = Array.from(document.querySelectorAll(
					'link[rel~="icon"], link[rel="apple-touch-icon"], link[rel="apple-touch-icon-precomposed"]'
				)) as HTMLLinkElement[];
				const score = (link: HTMLLinkElement) => {
					if (/\.svg(\?|#|$)/i.test(link.href) || link.type === 'image/svg+xml') return -1;
					const declared = parseInt(((link as any).sizes?.value || '').split('x')[0], 10);
					return declared || (link.rel.includes('apple') ? 180 : 16);
				};
				const best = links.filter(link => link.href).sort((a, b) => score(b) - score(a))[0];
				return best && score(best) >= 0 ? best.href : null;
			},
		});
		return (results?.[0] as any)?.result ?? null;
	} catch {
		return null;
	}
}

// Same steps as the settings page's "Import all settings", without its
// confirm(): the user opted in to this file in the app.
async function androidImportSettings(json: string): Promise<void> {
	const settings = JSON.parse(json);
	if (!settings || typeof settings !== 'object' || Array.isArray(settings)
			|| !Array.isArray(settings.template_list)) {
		throw new Error('Not a Web Clipper settings export');
	}
	for (const id of settings.template_list) {
		const key = `template_${id}`;
		const value = settings[key];
		if (value === undefined) continue;
		const compressed = Array.isArray(value) && value.every((chunk: any) => typeof chunk === 'string');
		if (!compressed) {
			const data = compressToUTF16(JSON.stringify(value));
			const chunks: string[] = [];
			for (let i = 0; i < data.length; i += 8000) {
				chunks.push(data.slice(i, i + 8000));
			}
			settings[key] = chunks;
		}
	}
	androidImporting = true;
	try {
		await browser.storage.sync.clear();
		await browser.storage.sync.set(settings);
		await androidRememberSyncedSettings();
	} finally {
		androidImporting = false;
	}
}

// Same content as the settings page's "Export all settings".
async function androidExportSettings(): Promise<string> {
	const data: any = await browser.storage.sync.get(null);
	for (const id of data.template_list || []) {
		const key = `template_${id}`;
		if (Array.isArray(data[key])) {
			try {
				data[key] = JSON.parse(decompressFromUTF16(data[key].join('')));
			} catch (error) {
				console.error(`Android bridge: could not unpack template ${id}`, error);
			}
		}
	}
	return JSON.stringify(data, null, 2);
}

// --- Writing changes back to the settings file ---
// The app follows a settings file. When the settings change here (templates,
// vaults, options…), the app gets a fresh export to write to that file.
// Usage counters and the migration marker change on their own, so they don't
// count as a change. The fingerprint of the settings the file last matched
// is kept in local storage, since this event page is unloaded when idle.
const ANDROID_UNSYNCED_KEYS = new Set(['stats', 'history', 'ratings', 'migrationVersion']);
const ANDROID_FINGERPRINT_KEY = 'android_settings_fingerprint';
let androidChangeTimer: ReturnType<typeof setTimeout> | undefined;
let androidImporting = false;

function androidStableJson(value: any): string {
	if (Array.isArray(value)) {
		return '[' + value.map(androidStableJson).join(',') + ']';
	}
	if (value && typeof value === 'object') {
		return '{' + Object.keys(value).sort()
			.map(key => JSON.stringify(key) + ':' + androidStableJson(value[key])).join(',') + '}';
	}
	return JSON.stringify(value) ?? 'null';
}

async function androidSettingsFingerprint(): Promise<string> {
	const data: any = await browser.storage.sync.get(null);
	const settings: any = {};
	for (const key of Object.keys(data)) {
		if (!ANDROID_UNSYNCED_KEYS.has(key)) settings[key] = data[key];
	}
	const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(androidStableJson(settings)));
	return Array.from(new Uint8Array(digest)).map(b => b.toString(16).padStart(2, '0')).join('');
}

/** The settings as they are now match the file (just imported or exported). */
async function androidRememberSyncedSettings(): Promise<void> {
	await browser.storage.local.set({ [ANDROID_FINGERPRINT_KEY]: await androidSettingsFingerprint() });
}

async function androidCheckSettingsChange(): Promise<void> {
	if (!androidPort) return; // Checked again once the app connects.
	if (androidImporting) return; // The file is being applied; it remembers the result.
	const fingerprint = await androidSettingsFingerprint();
	const stored: any = await browser.storage.local.get(ANDROID_FINGERPRINT_KEY);
	const known = stored?.[ANDROID_FINGERPRINT_KEY];
	if (known === fingerprint) return;
	await browser.storage.local.set({ [ANDROID_FINGERPRINT_KEY]: fingerprint });
	if (known === undefined) return; // First run: nothing to compare with.
	try {
		androidPort?.postMessage({ type: 'settingsChanged', json: await androidExportSettings() });
	} catch {}
}

browser.storage.onChanged.addListener((changes: any, area: string) => {
	if (area !== 'sync') return;
	if (Object.keys(changes).every(key => ANDROID_UNSYNCED_KEYS.has(key))) return;
	// One save writes several keys (and an import clears first): wait for it to settle.
	clearTimeout(androidChangeTimer);
	androidChangeTimer = setTimeout(() => {
		androidCheckSettingsChange().catch(error => console.error('Android bridge: settings check failed', error));
	}, 1000);
});

async function androidHandle(message: any): Promise<void> {
	if (message?.action === 'exportSettings') {
		let json: string | null = null;
		try {
			json = await androidExportSettings();
			await androidRememberSyncedSettings();
		} catch (error) {
			console.error('Android bridge: settings export failed', error);
		}
		try {
			androidPort?.postMessage({ type: 'settingsExport', json });
		} catch {}
		return;
	}
	if (message?.action === 'importSettings') {
		let reply: any;
		try {
			await androidImportSettings(String(message.json ?? ''));
			reply = { type: 'settingsImported', ok: true };
		} catch (error: any) {
			console.error('Android bridge: settings import failed', error);
			reply = { type: 'settingsImported', ok: false, error: String(error?.message ?? error) };
		}
		try {
			androidPort?.postMessage(reply);
		} catch {}
		return;
	}
	const tabId = await androidActiveTabId();
	if (message?.action === 'getFavicon') {
		const iconUrl = tabId ? await androidFaviconUrl(tabId) : null;
		try {
			androidPort?.postMessage({ type: 'favicon', host: message.host, iconUrl });
		} catch {}
		return;
	}
	if (tabId) {
		try {
			if (message?.action === 'toggleReader') {
				await androidToggleReader(tabId);
			} else if (message?.action === 'setReader') {
				if ((await androidReaderActive(tabId)) !== !!message.enabled) {
					await androidToggleReader(tabId);
				}
			} else if (message?.action === 'toggleHighlighter') {
				await ensureContentScriptLoadedInBackground(tabId);
				await toggleHighlighterMode(tabId);
			}
		} catch (error) {
			console.error('Android bridge:', error);
		}
	}
	await androidPostState();
}

function androidConnect(): void {
	if (typeof (browser.runtime as any).connectNative !== 'function') return;
	try {
		androidPort = (browser.runtime as any).connectNative('webclipper');
	} catch {
		androidPort = null;
	}
	if (!androidPort) return;
	androidPort.onMessage.addListener((message: any) => {
		androidRetryDelay = 500;
		androidHandle(message);
	});
	// A change made while the app wasn't listening.
	androidCheckSettingsChange().catch(() => {});
	androidPort.onDisconnect.addListener(() => {
		// The app may not be listening yet (or was restarted): try again.
		androidPort = null;
		setTimeout(androidConnect, androidRetryDelay);
		androidRetryDelay = Math.min(androidRetryDelay * 2, 10000);
	});
}

// Changes made from the popup or the reader's own toolbar.
browser.runtime.onMessage.addListener((request: any) => {
	if (request?.action === 'highlighterModeChanged' || request?.action === 'readerModeChanged') {
		setTimeout(() => { androidPostState(); }, 150);
	}
	return undefined;
});

// The background is an event page: Firefox runs it only for events it has
// listeners for, and upstream only listens for onInstalled. Listening for
// onStartup makes it run on every app start, so the app gets its port.
browser.runtime.onStartup.addListener(() => {});

androidConnect();
