# Security

## Reporting a vulnerability

Please report security problems privately via
[GitHub's private vulnerability reporting](../../security/advisories/new) or
by email to hujudev@gmail.com, not in a public issue. You can expect a reply
within a week.

## Scope

The app handles web pages, links shared from other apps, and access to an
Obsidian vault folder the user grants. Of particular interest:

- links or page content that can make the app open something other than
  Obsidian, or write outside the files the user picked;
- leaks of clip history, which stays in app-private storage and holds no clip
  content;
- ways for a web page to reach the app's native bridge to the bundled
  extension.

Vulnerabilities in GeckoView or the upstream Obsidian Web Clipper should go to
Mozilla or Obsidian respectively.
