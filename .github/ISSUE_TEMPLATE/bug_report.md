---
name: Bug report
about: Report a defect in platform-pades-augmenter (POST /v1/extend)
title: '[BUG] '
labels: bug
assignees: ''
---

## Description
A clear description of the bug.

## Image version
`platform-pades-augmenter` tag or digest, and the EU DSS version (`/actuator` build info or `platform_build_info`).

## Request
HTTP status and the error body's `code` (`revoked`, `evidence_unavailable`, `bad_input`, `unavailable`), the `reason` from the log line, and the `request_id`. Sizes only; no document content.

## Steps to reproduce
1. 
2. 
3. 

## Expected behaviour
What you expected to happen.

## Actual behaviour
What actually happened. Do **not** paste PDFs, signatures, tokens or any document content: tender documents are customer content and are never logged.

## Minimal reproduction
Steps with `docker-compose.yaml` and `scripts/make-bt.sh` if the bug reproduces with the test PKI. Do not attach a real tender PDF.

## Additional context
Environment (OS, container, OpenBao version, TSA, augmenter version) and related issues.
