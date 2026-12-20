package fun.milkyway.bauthbridge.proxy.text;

import fun.milkyway.bauthbridge.proxy.config.BridgeConfig;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.md_5.bungee.api.CommandSender;
import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.TextComponent;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;

/**
 * Renders MiniMessage templates from config.yml into BungeeCord components. BungeeCord has no Adventure, so the
 * result goes through the legacy section format (hex colours as §x§r§r§g§g§b§b, which BungeeCord parses).
 * Placeholders are passed as name/value pairs; values are inserted unparsed.
 */
public final class Messages {

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
            .character(LegacyComponentSerializer.SECTION_CHAR)
            .hexColors()
            .useUnusualXRepeatedCharacterHexFormat()
            .build();

    private final MiniMessage miniMessage = MiniMessage.miniMessage();
    private final BridgeConfig config;

    public Messages(@NotNull BridgeConfig config) {
        this.config = config;
    }

    public @NotNull BaseComponent render(@NotNull String key, @NotNull String... placeholders) {
        return toBungee(miniMessage.deserialize(config.message(key), resolver(placeholders)));
    }

    /** Same as {@link #render} with one extra placeholder holding an already formatted BungeeCord component. */
    public @NotNull BaseComponent render(@NotNull String key, @NotNull String componentName,
                                         @NotNull BaseComponent componentValue, @NotNull String... placeholders) {
        var value = LEGACY.deserialize(TextComponent.toLegacyText(componentValue));
        var resolver = TagResolver.resolver(resolver(placeholders), Placeholder.component(componentName, value));
        return toBungee(miniMessage.deserialize(config.message(key), resolver));
    }

    public void send(@NotNull CommandSender to, @NotNull String key, @NotNull String... placeholders) {
        to.sendMessage(render(key, placeholders));
    }

    private static @NotNull TagResolver resolver(@NotNull String @NotNull [] placeholders) {
        if (placeholders.length % 2 != 0) {
            throw new IllegalArgumentException("placeholders must be name/value pairs");
        }
        var resolvers = new ArrayList<TagResolver>(placeholders.length / 2);
        for (int i = 0; i < placeholders.length; i += 2) {
            resolvers.add(Placeholder.unparsed(placeholders[i], placeholders[i + 1]));
        }
        return TagResolver.resolver(resolvers);
    }

    private static @NotNull BaseComponent toBungee(@NotNull Component component) {
        return TextComponent.fromLegacy(LEGACY.serialize(component));
    }
}
