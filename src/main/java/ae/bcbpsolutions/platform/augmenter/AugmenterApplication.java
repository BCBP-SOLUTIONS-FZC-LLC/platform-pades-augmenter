package ae.bcbpsolutions.platform.augmenter;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point of platform-pades-augmenter (LLD 3.1). Spring is used for web, actuator and
 * configuration only.
 */
@SpringBootApplication
public class AugmenterApplication {

    protected AugmenterApplication() {
        // not instantiated
    }

    public static void main(final String[] args) {
        SpringApplication.run(AugmenterApplication.class, args);
    }
}
