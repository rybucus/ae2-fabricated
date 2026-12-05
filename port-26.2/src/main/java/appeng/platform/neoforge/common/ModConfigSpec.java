/*
 * Unofficial Fabric port of Applied Energistics 2.
 * Copyright (c) 2026, Fabric port contributors.
 *
 * Licensed under the GNU Lesser General Public License v3.0 (see LICENSE).
 */

package appeng.platform.neoforge.common;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * FABRIC: A small re-implementation of the subset of NeoForge's ModConfigSpec that AE2 uses. Values are persisted as
 * a simple TOML file with the same layout NeoForge produces (one table per pushed section), so configuration files
 * can be moved between the NeoForge and Fabric versions.
 * <p>
 * Supported value types: boolean, int, double (with ranges), and enums.
 */
public final class ModConfigSpec {
    private static final Logger LOG = LoggerFactory.getLogger(ModConfigSpec.class);

    private final List<ConfigValue<?>> values;
    private final Map<String, String> sectionComments;
    @Nullable
    private Path file;
    @Nullable
    private String knownContent;

    private ModConfigSpec(List<ConfigValue<?>> values, Map<String, String> sectionComments) {
        this.values = values;
        this.sectionComments = sectionComments;
        for (var value : values) {
            value.spec = this;
        }
    }

    public List<ConfigValue<?>> getValues() {
        return values;
    }

    @Nullable
    public String getSectionComment(String section) {
        return sectionComments.get(section);
    }

    @Nullable
    public Path getFile() {
        return file;
    }

    /**
     * Loads the config from the given file (creating it with defaults if missing) and remembers the file for
     * {@link #save()} and {@link #reload()}.
     */
    public synchronized void load(Path file) {
        this.file = file;
        this.knownContent = null;
        if (Files.exists(file)) {
            String content;
            try {
                content = Files.readString(file, StandardCharsets.UTF_8);
            } catch (IOException e) {
                LOG.error("Failed to read config file {}, using defaults without overwriting it", file, e);
                values.forEach(ConfigValue::reset);
                return;
            }
            apply(content);
            knownContent = content;
        } else {
            values.forEach(ConfigValue::reset);
        }
        save();
    }

    /**
     * Re-reads the file if its content differs from what was last loaded or saved.
     *
     * @return true if values were re-read from the file
     */
    public synchronized boolean reload() {
        if (file == null || !Files.exists(file)) {
            return false;
        }
        String content;
        try {
            content = Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOG.warn("Failed to re-read config file {}", file, e);
            return false;
        }
        if (content.isBlank() || content.equals(knownContent)) {
            return false;
        }
        apply(content);
        knownContent = content;
        LOG.info("Reloaded config file {}", file);
        return true;
    }

    public synchronized void save() {
        if (file == null) {
            return;
        }
        var content = serialize();
        if (content.equals(knownContent)) {
            return;
        }
        try {
            Files.createDirectories(file.getParent());
            var temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(temp, content, StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            knownContent = content;
        } catch (IOException e) {
            LOG.error("Failed to write config file {}", file, e);
        }
    }

    private void apply(String content) {
        var parsed = parse(content.lines().toList());
        for (var value : values) {
            var raw = parsed.get(value.path);
            if (raw == null) {
                value.reset();
                continue;
            }
            try {
                value.setFromString(raw);
            } catch (RuntimeException e) {
                LOG.warn("Invalid value for {} in {}: {}. Using default.", value.path, file, raw);
                value.reset();
            }
        }
    }

    private String serialize() {
        var sb = new StringBuilder();
        String currentSection = null;
        for (var value : values) {
            var section = value.section;
            if (!section.equals(currentSection)) {
                if (!sb.isEmpty()) {
                    sb.append('\n');
                }
                var sectionComment = sectionComments.get(section);
                if (sectionComment != null) {
                    appendComment(sb, sectionComment, "");
                }
                if (!section.isEmpty()) {
                    sb.append('[').append(section).append("]\n");
                }
                currentSection = section;
            }
            var indent = section.isEmpty() ? "" : "\t";
            if (value.comment != null) {
                appendComment(sb, value.comment, indent);
            }
            var rangeComment = value.getRangeComment();
            if (rangeComment != null) {
                appendComment(sb, rangeComment, indent);
            }
            sb.append(indent).append(value.name).append(" = ").append(value.serialize()).append('\n');
        }
        return sb.toString();
    }

    private static void appendComment(StringBuilder sb, String comment, String indent) {
        for (var line : comment.split("\n")) {
            sb.append(indent).append('#').append(line.startsWith(" ") ? "" : " ").append(line).append('\n');
        }
    }

    private static Map<String, String> parse(List<String> lines) {
        var result = new LinkedHashMap<String, String>();
        var section = "";
        for (var line : lines) {
            line = line.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.substring(1, line.length() - 1).strip();
                continue;
            }
            var eq = line.indexOf('=');
            if (eq < 0) {
                continue;
            }
            var key = line.substring(0, eq).strip();
            var val = line.substring(eq + 1).strip();
            if (!val.startsWith("\"")) {
                var hash = val.indexOf('#');
                if (hash >= 0) {
                    val = val.substring(0, hash).strip();
                }
            } else {
                var end = val.indexOf('"', 1);
                if (end > 0) {
                    val = val.substring(1, end);
                }
            }
            result.put(section.isEmpty() ? key : section + "." + key, val);
        }
        return result;
    }

    public enum RestartType {
        NONE,
        WORLD,
        GAME
    }

    public static final class Builder {
        private final Deque<String> path = new ArrayDeque<>();
        private final List<ConfigValue<?>> values = new ArrayList<>();
        private final Map<String, String> sectionComments = new HashMap<>();
        @Nullable
        private String pendingComment;
        private RestartType pendingRestart = RestartType.NONE;

        public Builder comment(String comment) {
            if (pendingComment == null) {
                pendingComment = comment;
            } else {
                pendingComment = pendingComment + "\n" + comment;
            }
            return this;
        }

        public Builder worldRestart() {
            pendingRestart = RestartType.WORLD;
            return this;
        }

        public Builder gameRestart() {
            pendingRestart = RestartType.GAME;
            return this;
        }

        public Builder push(String name) {
            path.addLast(name);
            if (pendingComment != null) {
                sectionComments.put(String.join(".", path), pendingComment);
                pendingComment = null;
            }
            return this;
        }

        public Builder pop() {
            path.removeLast();
            return this;
        }

        private <T extends ConfigValue<?>> T add(String name, T value) {
            value.section = String.join(".", path);
            value.name = name;
            value.path = value.section.isEmpty() ? name : value.section + "." + name;
            value.comment = pendingComment;
            value.restartType = pendingRestart;
            pendingComment = null;
            pendingRestart = RestartType.NONE;
            values.add(value);
            return value;
        }

        public BooleanValue define(String name, boolean defaultValue) {
            return add(name, new BooleanValue(defaultValue));
        }

        public IntValue defineInRange(String name, int defaultValue, int min, int max) {
            return add(name, new IntValue(defaultValue, min, max));
        }

        public DoubleValue defineInRange(String name, double defaultValue, double min, double max) {
            return add(name, new DoubleValue(defaultValue, min, max));
        }

        public <T extends Enum<T>> EnumValue<T> defineEnum(String name, T defaultValue) {
            return add(name, new EnumValue<>(defaultValue));
        }

        public ModConfigSpec build() {
            return new ModConfigSpec(List.copyOf(values), Map.copyOf(sectionComments));
        }
    }

    public abstract static class ConfigValue<T> implements Supplier<T> {
        private final T defaultValue;
        protected volatile T value;
        String section = "";
        String name = "";
        String path = "";
        @Nullable
        String comment;
        RestartType restartType = RestartType.NONE;
        @Nullable
        ModConfigSpec spec;

        protected ConfigValue(T defaultValue) {
            this.defaultValue = defaultValue;
            this.value = defaultValue;
        }

        @Override
        public T get() {
            return value;
        }

        public T getDefault() {
            return defaultValue;
        }

        public void set(T value) {
            this.value = validate(value);
        }

        public void reset() {
            this.value = defaultValue;
        }

        public String getPath() {
            return path;
        }

        public String getSection() {
            return section;
        }

        public String getName() {
            return name;
        }

        @Nullable
        public String getComment() {
            return comment;
        }

        public RestartType restartType() {
            return restartType;
        }

        public void save() {
            if (spec != null) {
                spec.save();
            }
        }

        protected T validate(T value) {
            return value;
        }

        abstract void setFromString(String raw);

        String serialize() {
            return String.valueOf(value);
        }

        @Nullable
        String getRangeComment() {
            return null;
        }
    }

    public static final class BooleanValue extends ConfigValue<Boolean> implements BooleanSupplier {
        BooleanValue(boolean defaultValue) {
            super(defaultValue);
        }

        @Override
        public boolean getAsBoolean() {
            return value;
        }

        @Override
        void setFromString(String raw) {
            if (raw.equalsIgnoreCase("true")) {
                value = true;
            } else if (raw.equalsIgnoreCase("false")) {
                value = false;
            } else {
                throw new IllegalArgumentException(raw);
            }
        }
    }

    public static final class IntValue extends ConfigValue<Integer> {
        private final int min;
        private final int max;

        IntValue(int defaultValue, int min, int max) {
            super(defaultValue);
            this.min = min;
            this.max = max;
        }

        public int getAsInt() {
            return value;
        }

        public int getMin() {
            return min;
        }

        public int getMax() {
            return max;
        }

        @Override
        protected Integer validate(Integer value) {
            return Math.max(min, Math.min(max, value));
        }

        @Override
        void setFromString(String raw) {
            value = validate(Integer.parseInt(raw));
        }

        @Override
        String getRangeComment() {
            if (min == Integer.MIN_VALUE && max == Integer.MAX_VALUE) {
                return null;
            }
            return "Range: " + min + " ~ " + max;
        }
    }

    public static final class DoubleValue extends ConfigValue<Double> {
        private final double min;
        private final double max;

        DoubleValue(double defaultValue, double min, double max) {
            super(defaultValue);
            this.min = min;
            this.max = max;
        }

        public double getAsDouble() {
            return value;
        }

        public double getMin() {
            return min;
        }

        public double getMax() {
            return max;
        }

        @Override
        protected Double validate(Double value) {
            return Math.max(min, Math.min(max, value));
        }

        @Override
        void setFromString(String raw) {
            value = validate(Double.parseDouble(raw));
        }

        @Override
        String getRangeComment() {
            if (min <= Double.MIN_VALUE && max == Double.MAX_VALUE) {
                return null;
            }
            return "Range: " + (max == Double.MAX_VALUE ? "> " + min : min + " ~ " + max);
        }
    }

    public static final class EnumValue<T extends Enum<T>> extends ConfigValue<T> {
        EnumValue(T defaultValue) {
            super(defaultValue);
        }

        public Class<T> getEnumClass() {
            return getDefault().getDeclaringClass();
        }

        @Override
        void setFromString(String raw) {
            for (var constant : getEnumClass().getEnumConstants()) {
                if (constant.name().equalsIgnoreCase(raw)) {
                    value = constant;
                    return;
                }
            }
            throw new IllegalArgumentException(raw);
        }

        @Override
        String serialize() {
            return "\"" + value.name() + "\"";
        }

        @Override
        String getRangeComment() {
            var names = new ArrayList<String>();
            for (var constant : getEnumClass().getEnumConstants()) {
                names.add(constant.name());
            }
            return "Allowed Values: " + String.join(", ", names).toUpperCase(Locale.ROOT);
        }
    }
}
