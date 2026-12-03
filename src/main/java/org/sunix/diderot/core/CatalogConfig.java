package org.sunix.diderot.core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * The catalogs diderot searches, configured once per user rather than per project:
 * {@code $XDG_CONFIG_HOME/diderot/catalogs.yaml}, by default {@code ~/.config/diderot/catalogs.yaml}.
 *
 * <p>With no file, the list is the built-in default, sunix/ai-skills. The file is written the first
 * time the list changes, and from then on it is the whole list: removing the default writes
 * {@code catalogs: []}, which is remembered, rather than deleting the file, which would bring the
 * default back.
 */
@RegisterForReflection
@JsonIgnoreProperties(ignoreUnknown = true)
public class CatalogConfig {

    /** What a user gets before configuring anything. */
    public static final String DEFAULT_NAME = "sunix";
    public static final String DEFAULT_SOURCE = "git+https://github.com/sunix/ai-skills";

    /** A catalog name is what goes before the slash in {@code sunix/making-of}. */
    private static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9._-]*");

    public List<Catalog> catalogs = new ArrayList<>();

    @RegisterForReflection
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Catalog {
        public String name;
        /** A git repository, optionally narrowed to a directory: {@code git+<url>[#path]}. */
        public String source;

        public Catalog() {
        }

        public Catalog(String name, String source) {
            this.name = name;
            this.source = source;
        }
    }

    public static Path defaultPath() {
        String xdg = System.getenv("XDG_CONFIG_HOME");
        Path base = xdg != null && !xdg.isBlank() ? Path.of(xdg)
                : Path.of(System.getProperty("user.home"), ".config");
        return base.resolve("diderot").resolve("catalogs.yaml");
    }

    /** The configured catalogs, or the built-in default when nothing was ever configured. */
    public static CatalogConfig load(Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            CatalogConfig config = new CatalogConfig();
            config.catalogs.add(new Catalog(DEFAULT_NAME, DEFAULT_SOURCE));
            return config;
        }
        CatalogConfig config = Yaml.read(file, CatalogConfig.class);
        if (config == null) {
            config = new CatalogConfig();
        }
        if (config.catalogs == null) {
            config.catalogs = new ArrayList<>();
        }
        return config;
    }

    public void save(Path file) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        Yaml.write(file, this);
    }

    public Optional<Catalog> find(String name) {
        return catalogs.stream().filter(c -> c.name.equals(name)).findFirst();
    }

    public void add(String name, String source) {
        if (!NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Catalog name '" + name + "' should be lowercase letters,"
                    + " digits, '.', '_' or '-': it is what you type before the slash in <catalog>/<skill>.");
        }
        SourceRef ref = SourceRef.parse(source);
        if (ref.kind() != SourceRef.Kind.GIT) {
            throw new IllegalArgumentException("A catalog is a git repository (git+<url>[#path]);"
                    + " a registry cannot be listed the same way. Got " + source + ".");
        }
        find(name).ifPresent(existing -> {
            throw new IllegalStateException("Catalog '" + name + "' is already configured, from "
                    + existing.source + ". Remove it first to point it somewhere else.");
        });
        catalogs.add(new Catalog(name, source));
    }

    /** Returns false when there was no such catalog. */
    public boolean remove(String name) {
        return catalogs.removeIf(c -> c.name.equals(name));
    }
}
