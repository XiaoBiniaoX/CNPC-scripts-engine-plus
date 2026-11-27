package top.cnpcscripting.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import noppes.npcs.shared.client.gui.components.GuiBasic;
import noppes.npcs.shared.client.gui.components.GuiButtonNop;
import noppes.npcs.shared.client.gui.components.GuiCustomScrollNop;
import noppes.npcs.shared.client.gui.listeners.ICustomScrollListener;

import java.util.List;
import java.util.ArrayList;
import java.util.Locale;
import java.util.function.Consumer;

/** Native scrollable chooser; language names come from CNPC, including other addons. */
public final class LanguagePanel extends GuiBasic implements ICustomScrollListener {
    private final List<String> choices;
    private final String selected;
    private final Consumer<String> apply;
    private GuiCustomScrollNop list;

    public LanguagePanel(List<String> choices, String selected, Consumer<String> apply) {
        this.choices = List.copyOf(choices);
        this.selected = selected;
        this.apply = apply;
        drawDefaultBackground = false;
    }

    @Override public void init() {
        imageWidth = Math.min(300, width - 16);
        imageHeight = Math.min(240, height - 16);
        super.init();
        list = new GuiCustomScrollNop(this, 0);
        list.disabledSearch();
        list.setSize(imageWidth - 20, imageHeight - 64);
        list.guiLeft = guiLeft + 10;
        list.guiTop = guiTop + 30;
        list.setUnsortedList(choices.stream().map(name -> name.isEmpty()
                ? I18n.get("cnpcscripting.language.inherit") : name).toList());
        list.setSelectedIndex(choices.indexOf(selected));
        addScroll(list);
        addButton(new GuiButtonNop(this, 0, guiLeft + 10, guiTop + imageHeight - 26,
                (imageWidth - 24) / 2, 20, "gui.done"));
        addButton(new GuiButtonNop(this, 1, guiLeft + imageWidth / 2 + 2, guiTop + imageHeight - 26,
                (imageWidth - 24) / 2, 20, "gui.cancel"));
    }

    @Override public void buttonEvent(GuiButtonNop button) {
        if (button.id == 0 && list.getSelectedIndex() >= 0) {
            String language = choices.get(list.getSelectedIndex());
            close();
            apply.accept(language);
        } else close();
    }
    @Override public void scrollClicked(double x, double y, int button, GuiCustomScrollNop scroll) {}
    @Override public void scrollDoubleClicked(String selection, GuiCustomScrollNop scroll) { buttonEvent(getButton(0)); }

    @Override public void render(GuiGraphics g, int x, int y, float partial) {
        g.fill(0, 0, width, height, 0xA0101010);
        g.fill(guiLeft, guiTop, guiLeft + imageWidth, guiTop + imageHeight, 0xFF303030);
        g.fill(guiLeft + 1, guiTop + 1, guiLeft + imageWidth - 1, guiTop + imageHeight - 1, 0xFFC6C6C6);
        super.render(g, x, y, partial);
        g.drawString(font, I18n.get("cnpcscripting.language.choose"), guiLeft + 10, guiTop + 11, 0x202020, false);
        if (!list.isMouseOver(x, y)) return;
        for (int i = 0; i < choices.size(); i++) {
            if (!list.mouseInOption(x - list.guiLeft, y - list.guiTop, i)) continue;
            String name = choices.get(i);
            String kind = switch (name) {
                case "" -> "inherit";
                case "Python 3.15" -> "python";
                case "Java" -> "java";
                case "Groovy 4.x" -> "groovy";
                case "Zergatul" -> "zergatul";
                case "Lua 5.2 (LuaJ)" -> "lua";
                case "ES2024 (GraalJS)" -> "es2024";
                default -> {
                    String lower = name.toLowerCase(Locale.ROOT);
                    yield lower.contains("ecma") || lower.contains("javascript") || lower.contains("nashorn") || lower.equals("js")
                            ? "javascript" : "external";
                }
            };
            int wrap = Math.min(300, width - 24);
            List<FormattedCharSequence> lines = new ArrayList<>();
            lines.addAll(font.split(Component.literal(name.isEmpty() ? I18n.get("cnpcscripting.language.inherit") : name)
                    .withStyle(ChatFormatting.GOLD), wrap));
            lines.addAll(font.split(Component.translatable("cnpcscripting.engine." + kind + ".pros")
                    .withStyle(ChatFormatting.GREEN), wrap));
            lines.addAll(font.split(Component.translatable("cnpcscripting.engine." + kind + ".cons")
                    .withStyle(ChatFormatting.GRAY), wrap));
            g.renderTooltip(font, lines, x, y);
            break;
        }
    }
}
