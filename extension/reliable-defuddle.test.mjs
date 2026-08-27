import assert from "node:assert/strict";
import test from "node:test";

import { parseHTML } from "../upstream/obsidian-clipper/node_modules/linkedom/esm/index.js";
import ReliableDefuddle from "./reliable-defuddle.mjs";

test("uses the current page heading when head metadata belongs to the prior URL", () => {
  const { document } = parseHTML(`<!doctype html>
    <html>
      <head>
        <title>Previous clip</title>
        <meta property="og:title" content="Previous clip">
        <meta property="og:url" content="https://example.test/old">
      </head>
      <body>
        <main>
          <h1>Current article</h1>
          <p>This is the unmistakably current article body with enough words
          for extraction to retain the correct content.</p>
          <p>More current content makes this a readable article fixture.</p>
        </main>
      </body>
    </html>`);

  const result = new ReliableDefuddle(document, {
    url: "https://example.test/new",
  }).parse();

  assert.equal(result.title, "Current article");
  assert.match(result.content, /unmistakably current article body/);
});

test("keeps richer metadata when its canonical URL describes the current page", () => {
  const { document } = parseHTML(`<!doctype html>
    <html>
      <head>
        <title>Full current article title</title>
        <meta property="og:title" content="Full current article title">
        <meta property="og:url" content="https://example.test/articles/current">
      </head>
      <body>
        <main>
          <h1>Short heading</h1>
          <p>Current article body with sufficient readable text for Defuddle.</p>
        </main>
      </body>
    </html>`);

  const result = new ReliableDefuddle(document, {
    url: "https://example.test/articles/current?utm_source=share",
  }).parse();

  assert.equal(result.title, "Full current article title");
});

test("keeps a current rich title for a legitimate cross-site canonical", () => {
  const { document } = parseHTML(`<!doctype html>
    <html>
      <head>
        <title>Current full headline</title>
        <meta property="og:title" content="Current full headline">
        <meta property="og:url"
          content="https://canonical.publisher.test/articles/current">
      </head>
      <body>
        <main>
          <h1>Short headline</h1>
          <p>The mirrored article body is current and sufficiently readable.</p>
        </main>
      </body>
    </html>`);

  const result = new ReliableDefuddle(document, {
    url: "https://amp.publisher-cdn.test/articles/current",
  }).parse();

  assert.equal(result.title, "Current full headline");
});

test("detects identity query changes such as a different video id", () => {
  const { document } = parseHTML(`<!doctype html>
    <html>
      <head>
        <meta property="og:title" content="Old video">
        <meta property="og:url" content="https://video.test/watch?v=old">
      </head>
      <body>
        <main>
          <h1>New video</h1>
          <p>The transcript and description belong to the newly selected video.</p>
        </main>
      </body>
    </html>`);

  const result = new ReliableDefuddle(document, {
    url: "https://video.test/watch?v=new",
  }).parse();

  assert.equal(result.title, "New video");
});

test("detects an identity query omitted by stale metadata", () => {
  const { document } = parseHTML(`<!doctype html>
    <html>
      <head>
        <meta property="og:title" content="Channel landing page">
        <meta property="og:url" content="https://video.test/watch">
      </head>
      <body>
        <main>
          <h1>Selected interview</h1>
          <p>The transcript belongs to the selected interview video.</p>
        </main>
      </body>
    </html>`);

  const result = new ReliableDefuddle(document, {
    url: "https://video.test/watch?v=current",
  }).parse();

  assert.equal(result.title, "Selected interview");
});

test("detects stale hash-routed metadata", () => {
  const { document } = parseHTML(`<!doctype html>
    <html>
      <head>
        <meta property="og:title" content="Old workspace">
        <meta property="og:url" content="https://app.test/#/old">
      </head>
      <body>
        <main>
          <h1>Current dashboard</h1>
          <p>The dashboard body belongs to the current client-side route.</p>
        </main>
      </body>
    </html>`);

  const result = new ReliableDefuddle(document, {
    url: "https://app.test/#/current",
  }).parse();

  assert.equal(result.title, "Current dashboard");
});

test("parseAsync applies the same stale-title reconciliation", async () => {
  const { document } = parseHTML(`<!doctype html>
    <html>
      <head>
        <meta property="og:title" content="Previous async page">
        <meta property="og:url" content="https://example.test/old">
      </head>
      <body>
        <main>
          <h1>Current async article</h1>
          <p>The asynchronous extraction contains only current article text.</p>
        </main>
      </body>
    </html>`);

  const result = await new ReliableDefuddle(document, {
    url: "https://example.test/current",
  }).parseAsync();

  assert.equal(result.title, "Current async article");
  assert.match(result.content, /only current article text/);
});
