
// --- Android app bridge (appended by extension/android-source-loader.cjs) ---
// The app's page tool row toggles the reader and highlighter through a native
// port ("webclipper") and shows their state. Messages from the app:
//   { action: "getState" | "toggleReader" | "toggleHighlighter" }
//   { action: "setReader", enabled: boolean }
// Replies and pushes: { type: "state", reader: boolean, highlighter: boolean }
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

async function androidToggleReader(tabId: number): Promise<void> {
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

async function androidHandle(message: any): Promise<void> {
	const tabId = await androidActiveTabId();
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

androidConnect();
