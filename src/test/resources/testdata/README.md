# Test data

- `eudss-input-bt.pdf`: PAdES-B-T made by `pdfsign` (platform-sealing's `sl-r-1` generator, `tender-sample-classic.pdf` input, fluent API).
- `eudss-augmented.pdf`: that input extended by stock EU DSS 6.5.1 with the service's settings (`PdfBoxDefaultObjectFactory`, `setIncludeVRIDictionary(true)`, `PAdES_BASELINE_LT`); object listing in `eudss-augmented-objects.txt`.
- `eudss-pki.pem`: the throwaway test CA's public certificates (Root, both Intermediates, both leaves). No private keys.

`eudss-augmented.pdf` and its listing were regenerated in Phase 3 from this service's own code path with frozen evidence (the OCSP responses and CRL embedded in it). `contract/FrozenEvidenceTest` reproduces it from the same input and evidence: same length, input as byte prefix, same embedded certificates, CRL and OCSP responses, VRI key and dictionary key sets. **It is not byte-identical run to run**: EU DSS 6.5.1 writes a clock-derived second `/ID` element and iterates `/Certs` in a run-dependent order (which moves object numbers and offsets). This is a finding against LLD 15.3's byte-for-byte wording; `platform-sealing` does not depend on that order.

Handed back to `platform-sealing`: `eudss-augmented.pdf` passes its §7.5.4 acceptance (`pdf.CheckRevisions`) and `VerifyPDF` (level B-LT) when placed as `eudss-augmented-classic.pdf` with the PKI file in its order (root, tenant leaf, sealing intermediate, TSA intermediate).
