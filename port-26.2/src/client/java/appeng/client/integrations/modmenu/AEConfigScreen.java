/*
 * Unofficial Fabric port of Applied Energistics 2.
 * Copyright (c) 2026, Fabric port contributors.
 *
 * Licensed under the GNU Lesser General Public License v3.0 (see LICENSE).
 */

package appeng.client.integrations.modmenu;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.jetbrains.annotations.Nullable;

import dev.isxander.yacl3.api.ConfigCategory;
import dev.isxander.yacl3.api.LabelOption;
import dev.isxander.yacl3.api.Option;
import dev.isxander.yacl3.api.OptionDescription;
import dev.isxander.yacl3.api.OptionFlag;
import dev.isxander.yacl3.api.OptionGroup;
import dev.isxander.yacl3.api.YetAnotherConfigLib;
import dev.isxander.yacl3.api.controller.BooleanControllerBuilder;
import dev.isxander.yacl3.api.controller.DoubleFieldControllerBuilder;
import dev.isxander.yacl3.api.controller.EnumControllerBuilder;
import dev.isxander.yacl3.api.controller.IntegerFieldControllerBuilder;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import appeng.core.AEConfig;
import appeng.platform.neoforge.common.ModConfigSpec;
import appeng.platform.neoforge.common.ModConfigSpec.BooleanValue;
import appeng.platform.neoforge.common.ModConfigSpec.ConfigValue;
import appeng.platform.neoforge.common.ModConfigSpec.DoubleValue;
import appeng.platform.neoforge.common.ModConfigSpec.EnumValue;
import appeng.platform.neoforge.common.ModConfigSpec.IntValue;
import appeng.platform.neoforge.common.ModConfigSpec.RestartType;

public final class AEConfigScreen {
    private static final String KEY_PREFIX = "ae2.configuration.";
    private static final int COLLAPSE_ABOVE = 12;
    private static final Pattern WORD_BOUNDARY = Pattern.compile("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])");

    private AEConfigScreen() {
    }

    public static Screen create(@Nullable Screen parent) {
        var config = AEConfig.instance();
        return YetAnotherConfigLib.createBuilder()
                .title(Component.translatableWithFallback(KEY_PREFIX + "title", "Applied Energistics 2"))
                .category(category("Client", config.getClientSpec(), true))
                .category(category("Common", config.getCommonSpec(), !isOnRemoteServer()))
                .save(config::saveAndApply)
                .build()
                .generateScreen(parent);
    }

    private static boolean isOnRemoteServer() {
        var minecraft = Minecraft.getInstance();
        return minecraft.getConnection() != null && !minecraft.hasSingleplayerServer();
    }

    private static ConfigCategory category(String fallbackName, ModConfigSpec spec, boolean editable) {
        var file = spec.getFile();
        var fileName = file != null ? file.getFileName().toString() : fallbackName;
        var builder = ConfigCategory.createBuilder()
                .name(Component.translatableWithFallback(KEY_PREFIX + "section."
                        + fileName.replaceAll("[^a-zA-Z0-9]+", ".").toLowerCase(Locale.ROOT), fallbackName))
                .tooltip(Component.literal(fileName));
        if (!editable) {
            builder.option(LabelOption.create(Component.translatableWithFallback(KEY_PREFIX + "server_controlled",
                    "These settings are controlled by the server you are connected to.")
                    .withStyle(ChatFormatting.YELLOW)));
        }

        var sections = new LinkedHashMap<String, List<ConfigValue<?>>>();
        for (var value : spec.getValues()) {
            sections.computeIfAbsent(value.getSection(), section -> new ArrayList<>()).add(value);
        }
        for (var entry : sections.entrySet()) {
            var section = entry.getKey();
            var values = entry.getValue();
            if (section.isEmpty()) {
                values.forEach(value -> builder.option(option(value, editable)));
                continue;
            }
            var group = OptionGroup.createBuilder()
                    .name(Component.translatableWithFallback(KEY_PREFIX + section, humanize(lastSegment(section))))
                    .collapsed(values.size() > COLLAPSE_ABOVE);
            var comment = spec.getSectionComment(section);
            if (comment != null) {
                group.description(OptionDescription.of(Component.translatableWithFallback(
                        KEY_PREFIX + section + ".tooltip", comment.strip())));
            }
            values.forEach(value -> group.option(option(value, editable)));
            builder.group(group.build());
        }
        return builder.build();
    }

    private static Option<?> option(ConfigValue<?> value, boolean editable) {
        return switch (value) {
            case BooleanValue v -> configure(Option.<Boolean>createBuilder(), v, editable)
                    .controller(o -> BooleanControllerBuilder.create(o).coloured(true))
                    .build();
            case IntValue v -> configure(Option.<Integer>createBuilder(), v, editable)
                    .controller(o -> IntegerFieldControllerBuilder.create(o).range(v.getMin(), v.getMax()))
                    .build();
            case DoubleValue v -> configure(Option.<Double>createBuilder(), v, editable)
                    .controller(o -> DoubleFieldControllerBuilder.create(o).range(v.getMin(), v.getMax()))
                    .build();
            case EnumValue<?> v -> enumOption(v, editable);
            default -> throw new IllegalArgumentException("Unsupported config value type: " + value.getPath());
        };
    }

    private static <T extends Enum<T>> Option<T> enumOption(EnumValue<T> value, boolean editable) {
        return configure(Option.<T>createBuilder(), value, editable)
                .controller(o -> EnumControllerBuilder.create(o)
                        .enumClass(value.getEnumClass())
                        .formatValue(constant -> Component.translatableWithFallback(KEY_PREFIX + value.getName() + "."
                                + constant.name().toLowerCase(Locale.ROOT), constant.name())))
                .build();
    }

    private static <T> Option.Builder<T> configure(Option.Builder<T> builder, ConfigValue<T> value,
            boolean editable) {
        builder.name(Component.translatableWithFallback(KEY_PREFIX + value.getName(), humanize(value.getName())))
                .description(description(value))
                .binding(value.getDefault(), value::get, value::set)
                .available(editable);
        if (value.restartType() == RestartType.GAME) {
            builder.flag(OptionFlag.GAME_RESTART);
        }
        return builder;
    }

    private static OptionDescription description(ConfigValue<?> value) {
        var lines = new ArrayList<Component>();
        var comment = value.getComment();
        var tooltipKey = KEY_PREFIX + value.getName() + ".tooltip";
        if (comment != null || Language.getInstance().has(tooltipKey)) {
            lines.add(Component.translatableWithFallback(tooltipKey, comment != null ? comment.strip() : ""));
        }
        var range = range(value);
        if (range != null) {
            lines.add(range.withStyle(ChatFormatting.GRAY));
        }
        if (value.restartType() == RestartType.WORLD) {
            lines.add(Component.translatableWithFallback(KEY_PREFIX + "world_restart",
                    "Takes effect after rejoining the world.").withStyle(ChatFormatting.GOLD));
        } else if (value.restartType() == RestartType.GAME) {
            lines.add(Component.translatableWithFallback(KEY_PREFIX + "game_restart",
                    "Takes effect after restarting the game.").withStyle(ChatFormatting.GOLD));
        }
        lines.add(Component.literal(value.getPath()).withStyle(ChatFormatting.DARK_GRAY));
        return OptionDescription.of(lines.toArray(Component[]::new));
    }

    @Nullable
    private static MutableComponent range(ConfigValue<?> value) {
        if (value instanceof IntValue v && (v.getMin() != Integer.MIN_VALUE || v.getMax() != Integer.MAX_VALUE)) {
            return Component.translatableWithFallback(KEY_PREFIX + "range", "Range: %s ~ %s", v.getMin(), v.getMax());
        }
        if (value instanceof DoubleValue v && (v.getMin() > Double.MIN_VALUE || v.getMax() != Double.MAX_VALUE)) {
            if (v.getMax() == Double.MAX_VALUE) {
                return Component.translatableWithFallback(KEY_PREFIX + "range_min", "Range: > %s", v.getMin());
            }
            return Component.translatableWithFallback(KEY_PREFIX + "range", "Range: %s ~ %s", v.getMin(), v.getMax());
        }
        return null;
    }

    private static String lastSegment(String path) {
        return path.substring(path.lastIndexOf('.') + 1);
    }

    static String humanize(String key) {
        var words = WORD_BOUNDARY.split(key);
        var result = new StringBuilder();
        for (var word : words) {
            if (word.isEmpty()) {
                continue;
            }
            if (!result.isEmpty()) {
                result.append(' ');
            }
            result.append(word.substring(0, 1).toUpperCase(Locale.ROOT)).append(word.substring(1));
        }
        return result.toString();
    }
}
