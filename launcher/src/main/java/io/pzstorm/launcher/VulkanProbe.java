package io.pzstorm.launcher;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/**
 * Asks the system Vulkan loader which graphics cards the game JVM can reach, to decide whether the
 * Vulkan renderer is worth offering. The Vulkan calls run in a child of the game's own JVM ({@code
 * --vulkan-probe}), because a broken driver or overlay layer can take the calling process down.
 */
public final class VulkanProbe {

    public enum Status {
        /** A discrete card with enough memory. */
        RECOMMENDED,
        /** A card that meets the engine's minimum. */
        SUPPORTED,
        /** Vulkan is there, but no card meets the minimum. */
        UNSUPPORTED,
        /** No Vulkan loader or driver. */
        NO_VULKAN,
        /** The engine does not run on this operating system and processor. */
        UNSUPPORTED_PLATFORM,
        /** The probe did not finish, so nothing is known. */
        UNKNOWN
    }

    /** One physical device, as the child printed it. */
    public record Gpu(String name, int apiVersion, int type, long deviceLocalBytes) {

        /** The engine's {@code VulkanDevice} refuses anything below Vulkan 1.3. */
        boolean isUsable() {
            return apiVersion >= API_1_3 && type != TYPE_CPU;
        }

        boolean isRecommended() {
            return isUsable() && type == TYPE_DISCRETE && deviceLocalBytes >= RECOMMENDED_BYTES;
        }

        public String memoryLabel() {
            return String.format(Locale.ROOT, "%.0f GB", deviceLocalBytes / (double) (1L << 30));
        }
    }

    /** {@code gpu} is the card the status describes, or null. */
    public record Result(Status status, Gpu gpu) {

        /** Whether the player may turn the renderer on. An unknown card is theirs to try. */
        public boolean allowsRenderer() {
            return status == Status.RECOMMENDED
                    || status == Status.SUPPORTED
                    || status == Status.UNKNOWN;
        }
    }

    static final int API_1_3 = (1 << 22) | (3 << 12);
    static final int TYPE_DISCRETE = 2;
    static final int TYPE_CPU = 4;

    /** Cards sold as 8 GB report a little less than 8 GiB. */
    static final long RECOMMENDED_BYTES = 7_500L << 20;

    static final String CHILD_FLAG = "--vulkan-probe";
    private static final String GPU_PREFIX = "gpu\t";
    private static final String NO_LOADER_LINE = "no-vulkan";
    private static final String DONE_LINE = "done";
    private static final long CHILD_TIMEOUT_SECONDS = 20;

    private static CompletableFuture<Result> pending;
    private static String pendingJvm;

    private VulkanProbe() {}

    /** Probes once for each game JVM and answers from memory after that. Never fails. */
    public static synchronized CompletableFuture<Result> detect(LauncherConfig config) {
        Path gameDir = config.resolveGameDir();
        Path jvm = gameDir == null ? null : config.resolveJvm(gameDir);
        String key = String.valueOf(jvm);
        if (pending == null || !key.equals(pendingJvm)) {
            pendingJvm = key;
            pending =
                    CompletableFuture.supplyAsync(() -> probe(gameDir, jvm))
                            .exceptionally(
                                    e -> {
                                        Log.warn("Graphics card check failed: " + e);
                                        return new Result(Status.UNKNOWN, null);
                                    });
        }
        return pending;
    }

    private static Result probe(Path gameDir, Path jvm) {
        if (jvm == null) {
            return new Result(Status.UNKNOWN, null);
        }
        Result platform = platformResult(ModChannel.platform(jvm));
        if (platform != null) {
            return platform;
        }
        try {
            Result result = judge(runChild(gameDir, jvm));
            Log.info("Graphics card check: " + describe(result));
            return result;
        } catch (IOException e) {
            Log.warn("Graphics card check failed: " + e.getMessage());
            return new Result(Status.UNKNOWN, null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(Status.UNKNOWN, null);
        }
    }

    /**
     * The platforms the engine itself accepts. macOS has no system Vulkan loader to ask, and the
     * mod ships its own for Apple silicon, so a Mac is judged by its processor alone.
     */
    static Result platformResult(String platform) {
        return switch (platform) {
            case "windows-x64", "linux-x64" -> null;
            case "macos-arm64" -> new Result(Status.SUPPORTED, null);
            default -> new Result(Status.UNSUPPORTED_PLATFORM, null);
        };
    }

    /** Null {@code lines} means the child died or said nothing useful. */
    static Result judge(List<String> lines) {
        if (lines == null || !(lines.contains(DONE_LINE) || lines.contains(NO_LOADER_LINE))) {
            return new Result(Status.UNKNOWN, null);
        }
        List<Gpu> gpus = new ArrayList<>();
        for (String line : lines) {
            Gpu gpu = parseGpu(line);
            if (gpu != null) {
                gpus.add(gpu);
            }
        }
        if (gpus.isEmpty()) {
            return new Result(Status.NO_VULKAN, null);
        }
        Gpu best = gpus.get(0);
        for (Gpu gpu : gpus) {
            if (rank(gpu) > rank(best)
                    || (rank(gpu) == rank(best)
                            && gpu.deviceLocalBytes() > best.deviceLocalBytes())) {
                best = gpu;
            }
        }
        Status status =
                best.isRecommended()
                        ? Status.RECOMMENDED
                        : best.isUsable() ? Status.SUPPORTED : Status.UNSUPPORTED;
        return new Result(status, best);
    }

    private static int rank(Gpu gpu) {
        return gpu.isRecommended() ? 2 : gpu.isUsable() ? 1 : 0;
    }

    static Gpu parseGpu(String line) {
        if (!line.startsWith(GPU_PREFIX)) {
            return null;
        }
        String[] parts = line.split("\t", 5);
        if (parts.length < 5) {
            return null;
        }
        try {
            return new Gpu(
                    parts[4].trim(),
                    Integer.parseInt(parts[1]),
                    Integer.parseInt(parts[2]),
                    Long.parseLong(parts[3]));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static String describe(Result result) {
        Gpu gpu = result.gpu();
        String card =
                gpu == null
                        ? ""
                        : gpu.name()
                                + " (Vulkan "
                                + (gpu.apiVersion() >>> 22)
                                + "."
                                + ((gpu.apiVersion() >>> 12) & 0x3ff)
                                + ", "
                                + gpu.memoryLabel()
                                + ")";
        return switch (result.status()) {
            case RECOMMENDED -> card + " is a good match for the Vulkan renderer";
            case SUPPORTED ->
                    gpu == null
                            ? "This Mac can run the Vulkan renderer"
                            : card
                                    + " can run the Vulkan renderer, but a dedicated card with 8 GB"
                                    + " or more is recommended";
            case UNSUPPORTED -> card + " does not support Vulkan 1.3, which the renderer needs";
            case NO_VULKAN -> "No Vulkan driver was found, so the renderer cannot run";
            case UNSUPPORTED_PLATFORM -> "The Vulkan renderer does not run on this system";
            case UNKNOWN -> "The graphics card could not be checked";
        };
    }

    private static List<String> runChild(Path gameDir, Path jvm)
            throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add(jvm.toString());
        command.add("--enable-native-access=ALL-UNNAMED");
        GameLaunch.addChildEncodingArgs(command);
        command.add("-cp");
        Path ownJar = WorkshopUpdate.ownJar();
        command.add(
                ownJar == null
                        ? System.getProperty("java.class.path")
                        : GameLaunch.pathArgFor(jvm, ownJar));
        command.add(LauncherMain.class.getName());
        command.add(CHILD_FLAG);

        ProcessBuilder pb = new ProcessBuilder(command);
        pb.directory(gameDir.toFile());
        pb.redirectErrorStream(true);
        Process child = pb.start();
        List<String> lines = new CopyOnWriteArrayList<>();
        Thread reader =
                new Thread(
                        () -> {
                            try (BufferedReader in =
                                    new BufferedReader(
                                            new InputStreamReader(
                                                    child.getInputStream(),
                                                    StandardCharsets.UTF_8))) {
                                String line;
                                while ((line = in.readLine()) != null) {
                                    lines.add(line);
                                }
                            } catch (IOException ignored) {
                                // a closed pipe ends the read, and the lines so far are judged
                            }
                        },
                        "vulkan-probe-output");
        reader.setDaemon(true);
        reader.start();
        if (!child.waitFor(CHILD_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            child.destroyForcibly();
            throw new IOException("no answer after " + CHILD_TIMEOUT_SECONDS + " s");
        }
        reader.join(TimeUnit.SECONDS.toMillis(2));
        if (child.exitValue() != 0) {
            Log.warn("Graphics card check exited with " + child.exitValue() + ": " + lines);
        }
        return lines;
    }

    /** Child entry. Prints one line for each device, then {@code done}. */
    static int runAsChild() {
        boolean windows =
                System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        try (Arena arena = Arena.ofConfined()) {
            SymbolLookup vulkan;
            try {
                vulkan =
                        SymbolLookup.libraryLookup(
                                windows ? "vulkan-1.dll" : "libvulkan.so.1", arena);
            } catch (IllegalArgumentException e) {
                System.out.println(NO_LOADER_LINE);
                return 0;
            }
            printDevices(vulkan, arena);
            System.out.println(DONE_LINE);
            return 0;
        } catch (Throwable t) {
            System.out.println("failed: " + t);
            return 1;
        }
    }

    private static void printDevices(SymbolLookup vulkan, Arena arena) throws Throwable {
        Linker linker = Linker.nativeLinker();
        ValueLayout.OfInt i32 = ValueLayout.JAVA_INT;
        java.lang.foreign.AddressLayout address = ValueLayout.ADDRESS;
        MethodHandle createInstance =
                handle(
                        linker,
                        vulkan,
                        "vkCreateInstance",
                        FunctionDescriptor.of(i32, address, address, address));
        MethodHandle destroyInstance =
                handle(
                        linker,
                        vulkan,
                        "vkDestroyInstance",
                        FunctionDescriptor.ofVoid(address, address));
        MethodHandle enumerateDevices =
                handle(
                        linker,
                        vulkan,
                        "vkEnumeratePhysicalDevices",
                        FunctionDescriptor.of(i32, address, address, address));
        MethodHandle deviceProperties =
                handle(
                        linker,
                        vulkan,
                        "vkGetPhysicalDeviceProperties",
                        FunctionDescriptor.ofVoid(address, address));
        MethodHandle memoryProperties =
                handle(
                        linker,
                        vulkan,
                        "vkGetPhysicalDeviceMemoryProperties",
                        FunctionDescriptor.ofVoid(address, address));

        // VkApplicationInfo asks for Vulkan 1.0, because a 1.0 loader rejects anything higher
        // and a device reports its own highest version either way
        MemorySegment appInfo = arena.allocate(48, 8);
        appInfo.set(i32, 44, 1 << 22);
        MemorySegment createInfo = arena.allocate(64, 8);
        createInfo.set(i32, 0, 1);
        createInfo.set(address, 24, appInfo);
        MemorySegment instanceOut = arena.allocate(address);
        int created = (int) createInstance.invokeExact(createInfo, MemorySegment.NULL, instanceOut);
        if (created != 0) {
            System.out.println("vkCreateInstance returned " + created);
            return;
        }
        MemorySegment instance = instanceOut.get(address, 0);
        try {
            MemorySegment count = arena.allocate(i32);
            int listed = (int) enumerateDevices.invokeExact(instance, count, MemorySegment.NULL);
            int devices = count.get(i32, 0);
            if (listed != 0 || devices <= 0) {
                return;
            }
            MemorySegment handles = arena.allocate(address, devices);
            int filled = (int) enumerateDevices.invokeExact(instance, count, handles);
            if (filled < 0) {
                return;
            }
            for (int i = 0; i < count.get(i32, 0); i++) {
                MemorySegment device = handles.getAtIndex(address, i);
                MemorySegment properties = arena.allocate(1024, 8);
                deviceProperties.invokeExact(device, properties);
                MemorySegment memory = arena.allocate(1024, 8);
                memoryProperties.invokeExact(device, memory);
                System.out.println(
                        GPU_PREFIX
                                + properties.get(i32, 0)
                                + "\t"
                                + properties.get(i32, 16)
                                + "\t"
                                + deviceLocalBytes(memory)
                                + "\t"
                                + properties.getString(20).replace('\t', ' '));
            }
        } finally {
            destroyInstance.invokeExact(instance, MemorySegment.NULL);
        }
    }

    /** Sums the heaps of a VkPhysicalDeviceMemoryProperties that carry the DEVICE_LOCAL bit. */
    private static long deviceLocalBytes(MemorySegment memory) {
        int heapCountOffset = 4 + 32 * 8;
        int heapsOffset = heapCountOffset + 4;
        int heaps = Math.min(memory.get(ValueLayout.JAVA_INT, heapCountOffset), 16);
        long bytes = 0;
        for (int i = 0; i < heaps; i++) {
            long heap = heapsOffset + 16L * i;
            if ((memory.get(ValueLayout.JAVA_INT, heap + 8) & 1) != 0) {
                bytes += memory.get(ValueLayout.JAVA_LONG, heap);
            }
        }
        return bytes;
    }

    private static MethodHandle handle(
            Linker linker, SymbolLookup vulkan, String name, FunctionDescriptor descriptor) {
        return linker.downcallHandle(vulkan.find(name).orElseThrow(), descriptor);
    }
}
