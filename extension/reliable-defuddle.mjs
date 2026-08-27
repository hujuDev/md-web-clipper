import Defuddle from "../upstream/obsidian-clipper/node_modules/defuddle/dist/index.js";

/**
 * Defuddle intentionally prefers OpenGraph/title metadata over a visible H1.
 * On dynamic same-tab navigations that metadata can still describe the prior
 * document even though the body has already changed. Only override the result
 * when the page itself gives us evidence of that mismatch.
 */
export function reconcileExtractedTitle(document, currentUrl, result) {
  const metadataUrl = firstMetadataUrl(document);
  if (
    !metadataUrl ||
    !currentUrl ||
    metadataDescribesCurrentPage(metadataUrl, currentUrl)
  ) {
    return result;
  }

  const currentHeading = cleanText(document.querySelector("h1")?.textContent);
  if (
    !currentHeading ||
    titlesCouldDescribeSamePage(result?.title, currentHeading)
  ) {
    return result;
  }

  return {
    ...result,
    title: currentHeading,
  };
}

export function metadataDescribesCurrentPage(metadataUrl, currentUrl) {
  let metadata;
  let current;
  try {
    metadata = new URL(metadataUrl, currentUrl);
    current = new URL(currentUrl);
  } catch {
    return true;
  }

  // Cross-site canonical URLs are common for AMP pages, syndication, and CDN
  // mirrors. They are not enough evidence to discard an otherwise good title.
  if (normalizeHost(metadata.hostname) !== normalizeHost(current.hostname)) {
    return true;
  }

  if (normalizePath(metadata.pathname) !== normalizePath(current.pathname)) {
    return false;
  }

  // Compare non-tracking parameters as identity. This catches dynamic routes
  // such as /watch?v=old versus /watch?v=new while allowing a canonical URL to
  // omit utm_*, fbclid, and similar share-only decoration.
  if (!sameIdentityQuery(metadata.searchParams, current.searchParams)) {
    return false;
  }

  if (metadata.hash) {
    return metadata.hash === current.hash;
  }
  if (isHashRoute(current.hash)) {
    return false;
  }
  return true;
}

export default class ReliableDefuddle extends Defuddle {
  constructor(document, options = {}) {
    super(document, options);
    this.reliableDocument = document;
    this.reliableUrl = options.url || document.URL || "";
  }

  parse(...args) {
    return reconcileExtractedTitle(
      this.reliableDocument,
      this.reliableUrl,
      super.parse(...args),
    );
  }

  async parseAsync(...args) {
    return reconcileExtractedTitle(
      this.reliableDocument,
      this.reliableUrl,
      await super.parseAsync(...args),
    );
  }
}

function firstMetadataUrl(document) {
  const openGraph = document.querySelector('meta[property="og:url"]')
    ?.getAttribute("content");
  if (cleanText(openGraph)) {
    return openGraph;
  }

  const canonical = document.querySelector('link[rel~="canonical"]')
    ?.getAttribute("href");
  return cleanText(canonical);
}

function normalizeHost(hostname) {
  return hostname.toLowerCase().replace(/^www\./, "");
}

function normalizePath(pathname) {
  const normalized = pathname.replace(/\/+$/, "");
  return normalized || "/";
}

function sameIdentityQuery(metadataParams, currentParams) {
  const metadata = identityEntries(metadataParams);
  const current = identityEntries(currentParams);
  if (metadata.length !== current.length) {
    return false;
  }
  return metadata.every((entry, index) => entry === current[index]);
}

function identityEntries(searchParams) {
  return [...searchParams]
    .filter(([name]) => !isTrackingParameter(name))
    .map(([name, value]) => `${name}\u0000${value}`)
    .sort();
}

function isTrackingParameter(name) {
  const normalized = name.toLowerCase();
  return (
    normalized.startsWith("utm_") ||
    [
      "fbclid",
      "gclid",
      "dclid",
      "msclkid",
      "mc_cid",
      "mc_eid",
      "ref",
      "referrer",
    ].includes(normalized)
  );
}

function isHashRoute(hash) {
  return hash.startsWith("#/") || hash.startsWith("#!");
}

function titlesCouldDescribeSamePage(extractedTitle, heading) {
  const titleTokens = new Set(meaningfulTokens(extractedTitle));
  const headingTokens = new Set(meaningfulTokens(heading));
  if (!titleTokens.size || !headingTokens.size) {
    return cleanText(extractedTitle) === cleanText(heading);
  }
  let shared = 0;
  for (const token of headingTokens) {
    if (titleTokens.has(token)) {
      shared++;
    }
  }
  return shared / Math.min(titleTokens.size, headingTokens.size) > 2 / 3;
}

function meaningfulTokens(value) {
  return (cleanText(value)
    .normalize("NFKC")
    .toLocaleLowerCase()
    .match(/[\p{L}\p{N}]+/gu) || [])
    .filter((token) => token.length >= 3 || /^\p{N}+$/u.test(token));
}

function cleanText(value) {
  return value?.replace(/\s+/g, " ").trim() || "";
}
