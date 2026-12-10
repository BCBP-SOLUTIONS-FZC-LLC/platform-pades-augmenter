package ae.bcbpsolutions.platform.augmenter;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class AugmenterApplicationTest {

    /** Skeleton check: the application's base package is the one LLD 3.3 fixes (AUG-OQ-3). */
    @Test
    void basePackageMatchesLld() {
        assertEquals("ae.bcbpsolutions.platform.augmenter",
                AugmenterApplication.class.getPackageName());
    }
}
