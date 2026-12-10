# Test data

- `eudss-input-bt.pdf`: PAdES-B-T made by `pdfsign` (platform-sealing's `sl-r-1` generator, `tender-sample-classic.pdf` input, fluent API).
- `eudss-augmented.pdf`: that input extended by stock EU DSS 6.5.1 with the service's settings (`PdfBoxDefaultObjectFactory`, `setIncludeVRIDictionary(true)`, `PAdES_BASELINE_LT`); object listing in `eudss-augmented-objects.txt`.
- `eudss-pki.pem`: the throwaway test CA's public certificates (Root, both Intermediates, both leaves). No private keys.

Provisional (AUG-R-1): this output is **not yet byte-reproducible**; the frozen-evidence test of LLD 15.3 (Phase 3) makes it so.
