package io.pzstorm.storm.core;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import com.google.common.collect.ImmutableSet;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.security.cert.Certificate;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.Nullable;

/**
 * This is a custom {@code ClassLoader} used to define, transform and load Project Zomboid classes.
 * It is initially invoked by {@link StormLauncher} when launching the game.
 */
@SuppressWarnings("WeakerAccess")
public class StormClassLoader extends ClassLoader {

    /**
     * {@code Set} of class prefixes that mark classes to not load with this {@code ClassLoader}. If
     * a class matches this patter it's loading will be delegated to the parent loader. Classes
     * matching this prefix are causing exceptions when loaded with this {@code ClassLoader}, and
     * they also do not need to be loaded with this {@code ClassLoader}.
     */
    private static final ImmutableSet<String> CLASS_BLACKLIST =
            ImmutableSet.of(
                    "java.",
                    "org.objectweb.asm.",
                    "sun.",
                    "com.sun.",
                    "org.xml.",
                    "org.w3c.",
                    "javax.script.",
                    "javax.management.",
                    "javax.imageio.",
                    "javax.xml.",
                    "jdk.internal.reflect.",
                    "io.pzstorm.storm.core.StormBootstrap",
                    "io.pzstorm.storm.core.StormClassLoader");

    /**
     * {@code ClassLoader} that is the parent of this {@code ClassLoader}. When loading classes,
     * those classes not matching the whitelist pattern will have their loading process delegated to
     * this {@code ClassLoader}.
     */
    private final ClassLoader parentClassLoader;

    /** {@code URLClassLoader} responsible for loading mod classes and assets. */
    private URLClassLoader modResourceLoader;

    /** One protection domain per jar or class directory that classes were defined from. */
    private final Map<String, ProtectionDomain> protectionDomains = new ConcurrentHashMap<>();

    /** Runtime-added library jars; null until {@link #addLibraries} runs. */
    private volatile @Nullable URLClassLoader libraryLoader;

    /**
     * Create {@code StormClassLoader} with additional locations to search for resources.
     *
     * @param resourceLocations the URLs from which to load classes and resources.
     */
    StormClassLoader(URL[] resourceLocations) {
        parentClassLoader = getClass().getClassLoader();
        modResourceLoader = new URLClassLoader(resourceLocations);
    }

    public StormClassLoader() {
        LOGGER.debug("Initialized StormClassLoader");
        parentClassLoader = getClass().getClassLoader();
        modResourceLoader = new URLClassLoader("modResourceLoader", new URL[0], getParent());
    }

    /**
     * Returns {@code true} if at least one prefix pattern in blacklist matches the given name. When
     * a class name is considered <i>blacklisted</i> it will not be loaded by this {@code
     * ClassLoader}.
     */
    @Contract(pure = true)
    public static boolean isBlacklistedClass(String name) {
        return CLASS_BLACKLIST.stream().anyMatch(name::startsWith);
    }

    /**
     * Returns {@code true} if the class with the given binary name is part of the JDK runtime
     * image. JDK classes must be delegated to the parent loader: defining them here would create a
     * second class identity in this loader's unnamed module, detached from {@code java.base}. SPI
     * lookups then fail because JDK provider implementations extend the {@code java.base} types
     * (e.g. {@code javax.net.ssl.TrustManagerFactory} rejecting the JDK's own {@code
     * TrustManagerFactoryImpl}, which broke all TLS including the game's Discord bot).
     */
    public static boolean isJdkRuntimeClass(String name) {
        return ClassLoader.getPlatformClassLoader().getResource(name.replace('.', '/') + ".class")
                != null;
    }

    /**
     * Reinitialize mod resource loader instance. This method should be called after new mods have
     * been loaded by {@link StormModLoader} since new {@code URL}s have to be added to loader
     * classpath.
     */
    void setModResourceLoader(URLClassLoader classLoader) {
        modResourceLoader = classLoader;
    }

    /**
     * Adds jars whose classes this loader defines on demand, after mod jars and before the parent.
     * Classes come out in this loader next to the game's own, so a library can link against the
     * game's copy of a shared dependency.
     */
    public synchronized void addLibraries(URL... urls) {
        URLClassLoader current = libraryLoader;
        URL[] previous = current == null ? new URL[0] : current.getURLs();
        URL[] all = Arrays.copyOf(previous, previous.length + urls.length);
        System.arraycopy(urls, 0, all, previous.length, urls.length);
        libraryLoader = new URLClassLoader("stormLibraries", all, null);
    }

    private @Nullable URL findLibraryResource(String name) {
        URLClassLoader libraries = libraryLoader;
        return libraries == null ? null : libraries.findResource(name);
    }

    @Override
    public @Nullable URL getResource(String name) {
        Objects.requireNonNull(name);

        URL url = modResourceLoader.getResource(name);
        if (url == null) {
            url = findLibraryResource(name);
        }
        return url == null ? parentClassLoader.getResource(name) : url;
    }

    @Override
    protected @Nullable URL findResource(String name) {
        URL url = modResourceLoader.findResource(name);
        return url == null ? findLibraryResource(name) : url;
    }

    /**
     * Defines and returns a package by name in this {@code ClassLoader}.
     *
     * @param name name of the package to define.
     * @return instance of {@link Package} defined or {@code null} if no package defined.
     * @throws IllegalArgumentException if package name duplicates an existing package either in
     *     this class loader or one of its ancestors
     */
    @Nullable
    Package definePackageForName(String name) {
        int pkgDelimiterPos = name.lastIndexOf('.');
        if (pkgDelimiterPos > 0) {
            String pkgString = name.substring(0, pkgDelimiterPos);
            if (getDefinedPackage(pkgString) == null) {
                return definePackage(pkgString, null, null, null, null, null, null, null);
            }
        }
        return null;
    }

    /**
     * Returns {@code true} if this loader has been recorded by the Java virtual machine as an
     * initiating loader of a class with the given binary name. Otherwise {@code null} is returned.
     *
     * @return {@code true} if class with given name has been loaded, {@code false} otherwise.
     */
    public boolean isClassLoaded(String name) {
        return findLoadedClass(name) != null;
    }

    @Override
    public Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        // make sure our loading is not interrupted by other operations
        synchronized (getClassLoadingLock(name)) {
            return loadClassInternal(name, resolve);
        }
    }

    /**
     * Loads the class with the specified binary name. This method will get called every time a
     * class is about to be loaded by this {@code ClassLoader}. It is called before the class is
     * defined or loaded into JVM, which allows us to manipulate the class to our desire.
     *
     * @param name the binary name of the class.
     * @param resolve if {@code true} then resolve the class.
     * @return the resulting {@code Class} object.
     * @throws ClassNotFoundException if the class could not be found.
     */
    private Class<?> loadClassInternal(String name, boolean resolve) throws ClassNotFoundException {
        Class<?> clazz = findLoadedClass(name);
        if (clazz == null) {
            LOGGER.trace("Preparing to load class {}", name);
            if (!isBlacklistedClass(name) && !isJdkRuntimeClass(name)) {
                LOGGER.trace("Loading {} with StormClassLoader", name);
                try {
                    String classFileName = getClassFileName(name);
                    URL resource = getResource(classFileName);
                    byte[] input =
                            resource == null ? new byte[0] : readAllBytes(resource.openStream());

                    if (StormBootstrap.hasLoaded()) {
                        input = StormBootstrap.applyAllTransformers(name, input);
                    }
                    if (input.length > 0) {
                        // package has to be created before we define the class
                        definePackageForName(name);

                        clazz =
                                defineClass(
                                        name,
                                        input,
                                        0,
                                        input.length,
                                        protectionDomainFor(resource, classFileName));
                        if (clazz.getClassLoader() == this) {
                            LOGGER.trace("Successfully loaded {} with StormClassLoader", name);
                        } else
                            throw new RuntimeException(
                                    "Unable to load class with StormClassLoader");
                    }
                } catch (IOException | ReflectiveOperationException e) {
                    throw new RuntimeException(e);
                }
            }
        }

        if (clazz == null) {
            LOGGER.trace("Loading with application class loader");
            clazz = parentClassLoader.loadClass(name);
        }
        if (resolve) {
            resolveClass(clazz);
        }
        return clazz;
    }

    @Override
    public @Nullable InputStream getResourceAsStream(String name) {
        Objects.requireNonNull(name);

        InputStream inputStream = modResourceLoader.getResourceAsStream(name);
        if (inputStream == null) {
            URL library = findLibraryResource(name);
            if (library != null) {
                try {
                    inputStream = library.openStream();
                } catch (IOException e) {
                    LOGGER.warn("Unable to read library resource {}", name, e);
                }
            }
        }
        return inputStream == null ? parentClassLoader.getResourceAsStream(name) : inputStream;
    }

    /**
     * Returns the jar or class directory that holds the given class file, or {@code null} when the
     * resource URL has another shape. Game code reads this back through {@code
     * Class.getProtectionDomain().getCodeSource().getLocation()} (the game's {@code
     * IntegrityReport} throws when it is null).
     */
    static @Nullable URL codeSourceLocation(URL resource, String classFileName) {
        String external = resource.toExternalForm();
        String location;
        if ("jar".equals(resource.getProtocol())) {
            int separator = external.indexOf("!/");
            if (separator < 0) {
                return null;
            }
            location = external.substring("jar:".length(), separator);
        } else if ("file".equals(resource.getProtocol()) && external.endsWith(classFileName)) {
            location = external.substring(0, external.length() - classFileName.length());
        } else {
            return null;
        }
        try {
            return URI.create(location).toURL();
        } catch (IllegalArgumentException | IOException e) {
            return null;
        }
    }

    private @Nullable ProtectionDomain protectionDomainFor(URL resource, String classFileName) {
        URL location = codeSourceLocation(resource, classFileName);
        if (location == null) {
            return null;
        }
        return protectionDomains.computeIfAbsent(
                location.toExternalForm(),
                key ->
                        new ProtectionDomain(
                                new CodeSource(location, (Certificate[]) null), null, this, null));
    }

    /** Converts the given class name to a file name. */
    @Contract(pure = true)
    private String getClassFileName(String name) {
        return name.replace('.', '/') + ".class";
    }

    /**
     * Reads the {@code Class} with given name into a {@code byte} array and return the result.
     *
     * @param name name of the {@code Class} to read.
     * @return {@code byte} array read from {@code Class} or an empty array if the {@code Class}
     *     with the given name could not be found.
     * @throws IOException if an I/O error occurred while reading or writing to stream.
     */
    byte[] getRawClassByteArray(String name) throws IOException {
        return readAllBytes(getResourceAsStream(getClassFileName(name)));
    }

    private static byte[] readAllBytes(@Nullable InputStream stream) throws IOException {
        try (InputStream inputStream = stream) {
            if (inputStream == null) {
                return new byte[0];
            }
            int a = inputStream.available();
            ByteArrayOutputStream outputStream = new ByteArrayOutputStream(a < 32 ? 32768 : a);
            int len;
            byte[] buffer = new byte[8192];
            while ((len = inputStream.read(buffer)) > 0) {
                outputStream.write(buffer, 0, len);
            }
            return outputStream.toByteArray();
        }
    }
}
