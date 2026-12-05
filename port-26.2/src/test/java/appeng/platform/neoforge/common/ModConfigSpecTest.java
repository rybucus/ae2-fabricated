/*
 * Unofficial Fabric port of Applied Energistics 2.
 * Copyright (c) 2026, Fabric port contributors.
 *
 * Licensed under the GNU Lesser General Public License v3.0 (see LICENSE).
 */

package appeng.platform.neoforge.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import appeng.platform.neoforge.common.ModConfigSpec.BooleanValue;
import appeng.platform.neoforge.common.ModConfigSpec.DoubleValue;
import appeng.platform.neoforge.common.ModConfigSpec.EnumValue;
import appeng.platform.neoforge.common.ModConfigSpec.IntValue;
import appeng.platform.neoforge.common.ModConfigSpec.RestartType;

class ModConfigSpecTest {
    enum Mode {
        DEFAULT,
        INFINITE
    }

    @TempDir
    Path dir;

    private ModConfigSpec spec;
    private BooleanValue flag;
    private IntValue count;
    private DoubleValue ratio;
    private EnumValue<Mode> mode;
    private Path file;

    @BeforeEach
    void setUp() {
        var builder = new ModConfigSpec.Builder();
        builder.comment("General settings");
        builder.push("general");
        flag = builder.comment("A flag").define("flag", true);
        count = builder.worldRestart().defineInRange("count", 5, 1, 10);
        builder.pop();
        builder.push("other");
        ratio = builder.defineInRange("ratio", 0.5, 0.0, 1.0);
        mode = builder.gameRestart().defineEnum("mode", Mode.DEFAULT);
        builder.pop();
        spec = builder.build();
        file = dir.resolve("test.toml");
    }

    @Test
    void createsFileWithDefaultsAndComments() throws IOException {
        spec.load(file);

        assertThat(read()).isEqualTo("""
                # General settings
                [general]
                \t# A flag
                \tflag = true
                \t# Range: 1 ~ 10
                \tcount = 5

                [other]
                \t# Range: 0.0 ~ 1.0
                \tratio = 0.5
                \t# Allowed Values: DEFAULT, INFINITE
                \tmode = "DEFAULT"
                """);
    }

    @Test
    void exposesMetadata() {
        assertThat(flag.getPath()).isEqualTo("general.flag");
        assertThat(flag.getSection()).isEqualTo("general");
        assertThat(flag.getName()).isEqualTo("flag");
        assertThat(flag.getComment()).isEqualTo("A flag");
        assertThat(spec.getSectionComment("general")).isEqualTo("General settings");
        assertThat(spec.getSectionComment("other")).isNull();
        assertThat(count.getMin()).isEqualTo(1);
        assertThat(count.getMax()).isEqualTo(10);
        assertThat(count.restartType()).isEqualTo(RestartType.WORLD);
        assertThat(ratio.restartType()).isEqualTo(RestartType.NONE);
        assertThat(mode.restartType()).isEqualTo(RestartType.GAME);
        assertThat(mode.getEnumClass()).isEqualTo(Mode.class);
    }

    @Test
    void readsClampsAndFallsBackToDefaults() throws IOException {
        write("""
                [general]
                flag = false
                count = 99
                [other]
                ratio = nonsense
                mode = "infinite"
                """);

        spec.load(file);

        assertThat(flag.get()).isFalse();
        assertThat(count.get()).isEqualTo(10);
        assertThat(ratio.get()).isEqualTo(0.5);
        assertThat(mode.get()).isEqualTo(Mode.INFINITE);
        assertThat(read()).contains("\tcount = 10\n", "\tratio = 0.5\n", "\tmode = \"INFINITE\"\n");
    }

    @Test
    void reloadIgnoresOwnWrites() {
        spec.load(file);
        flag.set(false);
        spec.save();

        assertThat(spec.reload()).isFalse();
        assertThat(flag.get()).isFalse();
    }

    @Test
    void reloadPicksUpExternalEdits() throws IOException {
        spec.load(file);
        write(read().replace("flag = true", "flag = false").replace("\tcount = 5\n", ""));
        count.set(7);

        assertThat(spec.reload()).isTrue();
        assertThat(flag.get()).isFalse();
        assertThat(count.get()).isEqualTo(5);
        assertThat(spec.reload()).isFalse();
    }

    @Test
    void reloadDoesNotRewriteTheFile() throws IOException {
        spec.load(file);
        var edited = "[general]\nflag = false\n";
        write(edited);

        assertThat(spec.reload()).isTrue();
        assertThat(read()).isEqualTo(edited);
    }

    @Test
    void reloadIgnoresBlankFile() throws IOException {
        spec.load(file);
        flag.set(false);
        spec.save();
        write("");

        assertThat(spec.reload()).isFalse();
        assertThat(flag.get()).isFalse();
    }

    @Test
    void saveSkipsUnchangedContent() throws IOException {
        spec.load(file);
        var modified = Files.getLastModifiedTime(file);
        Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.fromMillis(modified.toMillis() - 10_000));
        var backdated = Files.getLastModifiedTime(file);

        spec.save();

        assertThat(Files.getLastModifiedTime(file)).isEqualTo(backdated);
        assertThat(dir.resolve("test.toml.tmp")).doesNotExist();
    }

    private String read() throws IOException {
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    private void write(String content) throws IOException {
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }
}
