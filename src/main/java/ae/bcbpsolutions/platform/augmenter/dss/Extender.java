package ae.bcbpsolutions.platform.augmenter.dss;

import java.io.IOException;

/** The step that turns a B-T PDF into a B-LT PDF; a seam so tests can inject faulty output. */
@FunctionalInterface
public interface Extender {
    byte[] extend(byte[] pdf) throws IOException;
}
