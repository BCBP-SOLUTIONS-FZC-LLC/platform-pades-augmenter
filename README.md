# platform-pades-augmenter
Stateless Java service on EKS that extends PAdES-B-T PDFs to PAdES-B-LT using EU DSS: fetches OCSP/CRL evidence from Platform PKI and embeds it in DSS/VRI. Called by platform-sealing via POST /v1/extend.
