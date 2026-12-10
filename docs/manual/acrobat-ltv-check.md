# Manual check: Adobe Acrobat LTV (LLD 15.3, `platform-sealing` §14.3 item 4)

Not automatable. Run once per EU DSS upgrade and before the first production deployment.

1. Take `src/test/resources/testdata/eudss-augmented.pdf` (or a fresh output of a DEV deployment sealed against the DEV PKI).
2. In Acrobat: Edit, Preferences, Signatures, Identities & Trusted Certificates, More; import the test Root CA from
   `src/test/resources/testdata/eudss-pki.pem` (first certificate) and mark it as a trusted root for certified documents.
3. Open the PDF and open the Signature panel.
4. Expected: the signature is valid; the status says the signature is LTV enabled (long-term validation information is embedded);
   the signature timestamp is shown as valid; "Signature is valid" holds with the network disconnected.
5. Record the Acrobat version, the date and the result in the release notes. A "revocation information not embedded"
   message, or a "document changed after signing" message, is a defect in this service (AUG-P2) and blocks release.
