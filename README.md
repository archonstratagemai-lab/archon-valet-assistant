# ARCHON VALET ASSISTANT

Offline-first owner assistant console: inquiries, draft approvals, quotes, appointments, invoices, reviews, daily brief, and decision rules — in one self-contained page, wrapped as an Android app with **no INTERNET permission**.

> **Status:** v1.2 APK built; probe-verified, phone proof in progress. Nothing published or sold. This public snapshot is demo-seeded: names, phone, and email are examples. The owner's seeded build, APKs, and signing keys are not included. Approval-per-send by design: the valet drafts, the owner sends.

## Run

Open `index.html` in any browser. State persists locally in the browser. The Android wrapper source is under `android/` (WebView loads only the bundled page, blocks network, local notifications for approvals and the daily brief).

## Design rules

- Routine decisions (booking, listed prices, reschedule) handled by rule; exceptions (discounts, refunds, legal, guarantees) always escalate to the owner
- Every draft waits in an approval queue; there is no send button
- Offline core on owner hardware; online may enhance, never gate
- Premium black/gold theme, all controls visible, no dead ends

Part of the [ARCHON AI Sovereign Multimodal Ecosystem](https://github.com/archonstratagemai-lab/archon-ai-sovereign-ecosystem).

## License

All rights reserved. No license is granted to use, copy, or distribute this code without written permission from the owner.
