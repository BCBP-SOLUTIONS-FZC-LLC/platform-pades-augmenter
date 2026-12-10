package ae.bcbpsolutions.platform.augmenter.dss;

import eu.europa.esig.dss.enumerations.SignatureLevel;
import eu.europa.esig.dss.model.DSSDocument;
import eu.europa.esig.dss.model.InMemoryDocument;
import eu.europa.esig.dss.pades.PAdESSignatureParameters;
import eu.europa.esig.dss.pades.signature.PAdESService;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

/** Calls {@code PAdESService.extendDocument} at PAdES-B-LT with a VRI dictionary (LLD 6.1). Memory only. */
public final class DssExtender implements Extender {
    private final PAdESService service;

    public DssExtender(final PAdESService service) {
        this.service = service;
    }

    @Override
    public byte[] extend(final byte[] pdf) throws IOException {
        PAdESSignatureParameters p = new PAdESSignatureParameters();
        p.setSignatureLevel(SignatureLevel.PAdES_BASELINE_LT);
        p.setIncludeVRIDictionary(true); // default is false; required by platform-sealing 7.5.2
        DSSDocument out = service.extendDocument(new InMemoryDocument(pdf), p);
        ByteArrayOutputStream bos = new ByteArrayOutputStream(pdf.length + 8192);
        out.writeTo(bos);
        return bos.toByteArray();
    }
}
