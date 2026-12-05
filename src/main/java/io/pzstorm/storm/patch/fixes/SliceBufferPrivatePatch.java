package io.pzstorm.storm.patch.fixes;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.core.StormClassTransformer;
import io.pzstorm.storm.patch.performance.WeaveCheck;
import net.bytebuddy.asm.AsmVisitorWrapper;
import net.bytebuddy.asm.MemberSubstitution;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Moves vanilla methods that use {@code SliceY.SliceBuffer} without {@code SliceY.SliceBufferLock}
 * onto a per-thread buffer ({@link io.pzstorm.storm.advice.apop.ThreadSliceBuffer}).
 *
 * <p>On SIGTERM the shutdown-hook thread runs {@code ServerMap.QueuedSaveAll} while the main loop
 * keeps loading cells. The locked savers on the hook thread then rewrite the shared buffer under an
 * unlocked main-thread load. On ATF this corrupted an {@code AnimalCell.load}, and the hook's own
 * apop save wrote foreign bytes that failed to load at the next boot, so vanilla respawned that
 * cell with wild animals. A per-thread buffer takes no lock, so it cannot deadlock against the hook
 * thread holding {@code SliceBufferLock}.
 *
 * <p>Fails soft. If a method no longer holds the audited number of {@code SliceBuffer} reads, or
 * any read survives the weave, the class is left vanilla and the mismatch is logged.
 *
 * <p>PZ-update re-validation: each site's read count, and whether the method gained a {@code
 * synchronized (SliceY.SliceBufferLock)} block (then it no longer needs this patch).
 */
public class SliceBufferPrivatePatch extends StormClassTransformer {

    private static final String HELPER = "io.pzstorm.storm.advice.apop.ThreadSliceBuffer";
    private static final String HELPER_INTERNAL = HELPER.replace('.', '/');
    private static final String SLICE_Y = "zombie.iso.SliceY";
    private static final String SLICE_Y_INTERNAL = SLICE_Y.replace('.', '/');
    private static final String FIELD = "SliceBuffer";

    /** A method to redirect: its name, JVM descriptor and audited number of buffer reads. */
    public record Site(String method, String descriptor, int reads) {}

    private final Site[] sites;

    public SliceBufferPrivatePatch(String className, Site... sites) {
        super(className);
        this.sites = sites;
    }

    @Override
    public byte[] transform(byte[] rawClass) {
        try {
            for (Site site : sites) {
                int reads =
                        WeaveCheck.countFieldReads(
                                rawClass,
                                site.method(),
                                site.descriptor(),
                                SLICE_Y_INTERNAL,
                                FIELD);
                if (reads != site.reads()) {
                    throw new IllegalStateException(
                            site.method()
                                    + " reads SliceBuffer "
                                    + reads
                                    + " time(s), expected "
                                    + site.reads());
                }
            }
            byte[] woven = super.transform(rawClass);
            for (Site site : sites) {
                WeaveCheck.require(
                        woven,
                        site.method(),
                        site.descriptor(),
                        HELPER_INTERNAL,
                        "get",
                        site.reads());
                int left =
                        WeaveCheck.countFieldReads(
                                woven, site.method(), site.descriptor(), SLICE_Y_INTERNAL, FIELD);
                if (left != 0) {
                    throw new IllegalStateException(
                            site.method() + " still reads SliceBuffer " + left + " time(s)");
                }
            }
            return woven;
        } catch (Throwable t) {
            LOGGER.error(
                    "SliceBufferPrivatePatch: {}; leaving {} on the shared SliceBuffer",
                    t.getMessage(),
                    className,
                    t);
            return rawClass;
        }
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        MethodDescription get =
                typePool.describe(HELPER)
                        .resolve()
                        .getDeclaredMethods()
                        .filter(ElementMatchers.named("get").and(ElementMatchers.takesArguments(0)))
                        .getOnly();
        for (Site site : sites) {
            AsmVisitorWrapper substitution =
                    MemberSubstitution.relaxed()
                            .field(
                                    ElementMatchers.named(FIELD)
                                            .and(
                                                    ElementMatchers.isDeclaredBy(
                                                            ElementMatchers.named(SLICE_Y))))
                            .onRead()
                            .replaceWith(get)
                            .on(
                                    ElementMatchers.named(site.method())
                                            .and(ElementMatchers.hasDescriptor(site.descriptor())));
            builder = builder.visit(substitution);
        }
        return builder;
    }
}
