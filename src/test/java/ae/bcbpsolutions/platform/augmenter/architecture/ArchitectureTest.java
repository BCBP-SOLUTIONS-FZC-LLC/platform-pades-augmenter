package ae.bcbpsolutions.platform.augmenter.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Pins the package layering of ARCHITECTURE.md ("Package dependency graph", "Layer model"). The allowed edges below are
 * the ones the code has today, so a new import between packages fails the build and has to be argued in review and in
 * ARCHITECTURE.md (and docs/architecture/mermaid/package-dependencies.mmd). The graph has two known cycles
 * (observability with pki and dss, config with dss and pki); they are listed, not allowed to grow.
 */
class ArchitectureTest {
    private static final String BASE = "ae.bcbpsolutions.platform.augmenter";

    /** package -> the other module packages it may import. Keep in step with package-dependencies.mmd. */
    private static final Map<String, Set<String>> ALLOWED = Map.of(
            "api", Set.of("config", "extend", "limits", "observability"),
            "config", Set.of("dss", "extend", "limits", "observability", "pki"),
            "extend", Set.of("dss", "limits", "observability"),
            "dss", Set.of("config"),
            "pki", Set.of("config", "limits", "observability"),
            "limits", Set.of(),
            "observability", Set.of("dss", "limits", "pki"));

    private static JavaClasses classes;

    @BeforeAll
    static void importMainClasses() {
        classes = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS).importPackages(BASE);
    }

    private static String pkg(final JavaClass c) {
        String name = c.getPackageName();
        if (name.equals(BASE)) {
            return "(root)";
        }
        String rest = name.substring(BASE.length() + 1);
        int dot = rest.indexOf('.');
        return dot < 0 ? rest : rest.substring(0, dot);
    }

    @Test
    void everyModulePackageIsKnown() {
        Set<String> found = new TreeSet<>();
        classes.forEach(c -> found.add(pkg(c)));
        found.remove("(root)");
        assertThat(found).as("a new package needs a row in ALLOWED, in ARCHITECTURE.md and in the mermaid graph")
                .containsExactlyInAnyOrderElementsOf(ALLOWED.keySet());
    }

    @Test
    void packagesImportOnlyWhatTheGraphAllows() {
        List<String> breaches = new ArrayList<>();
        for (JavaClass c : classes) {
            String from = pkg(c);
            if (!ALLOWED.containsKey(from)) {
                continue;
            }
            c.getDirectDependenciesFromSelf().forEach(d -> {
                JavaClass target = d.getTargetClass();
                if (!target.getPackageName().startsWith(BASE)) {
                    return;
                }
                String to = pkg(target);
                if (!to.equals(from) && !to.equals("(root)") && !ALLOWED.get(from).contains(to)) {
                    breaches.add(c.getName() + " -> " + target.getName());
                }
            });
        }
        assertThat(breaches).as("imports between packages that ARCHITECTURE.md does not allow").isEmpty();
    }

    /** Only pki/ opens outbound connections (ARCHITECTURE.md, "Layer model"): AllowlistDataLoader and PkiHttp. */
    @Test
    void onlyPkiOpensOutboundConnections() {
        noClasses().that().resideOutsideOfPackage(BASE + ".pki..")
                .should().dependOnClassesThat().resideInAnyPackage("java.net.http..", "javax.net..", "org.apache.hc..",
                        "org.apache.http..", "okhttp3..", "org.springframework.web.client..", "org.springframework.http.client..")
                .orShould().dependOnClassesThat().haveFullyQualifiedName("java.net.Socket")
                .orShould().dependOnClassesThat().haveFullyQualifiedName("java.net.URLConnection")
                .orShould().dependOnClassesThat().haveFullyQualifiedName("java.net.HttpURLConnection")
                .check(classes);
    }

    /** AUG-P4 and DATA-1: no temp files, and no standard output or error as a log (a body could reach it). */
    @Test
    void noTempFilesAndNoConsoleOutput() {
        noClasses().should().callMethodWhere(com.tngtech.archunit.core.domain.JavaCall.Predicates.target(
                com.tngtech.archunit.base.DescribedPredicate.describe("a createTemp* method",
                        t -> t.getName().startsWith("createTemp"))))
                .check(classes);
        noClasses().should().accessField(System.class, "out").orShould().accessField(System.class, "err").check(classes);
    }

    @Test
    void noJavaUtilLoggingOrCommonsLogging() {
        noClasses().should().dependOnClassesThat().resideInAnyPackage("java.util.logging..", "org.apache.commons.logging..")
                .check(classes);
    }
}
