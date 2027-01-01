package de.hugomoney;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class HugoMoney implements ClientModInitializer {
    private record Rule(int sign, Pattern pattern) {}

    private final Path dir = FabricLoader.getInstance().getConfigDir();
    private final Path data = dir.resolve("hugomoney.properties");
    private final Path patterns = dir.resolve("hugomoney-patterns.txt");
    private final List<Rule> rules = new ArrayList<>();
    private BigDecimal today = BigDecimal.ZERO, total = BigDecimal.ZERO;
    private String date = LocalDate.now().toString();

    // + = Einnahme, - = Ausgabe. Die Klammer (...) faengt den Betrag.
    private static final String AMOUNT = "\\$?\\s?([0-9][0-9.,]*\\s?[kKmMbB]?)\\s?\\$?";
    private static final String DEFAULTS = String.join("\n",
        "+;^Du hast .*für " + AMOUNT + " verkauft",
        "+;^You sold .* for " + AMOUNT,
        "+;^Du hast " + AMOUNT + " von \\S+ (erhalten|bekommen)",
        "+;^You (have )?received " + AMOUNT + " from ",
        "+;^\\S+ hat dein.* für " + AMOUNT + " gekauft",
        "+;^\\S+ bought your .* for " + AMOUNT,
        "-;^Du hast \\S+ " + AMOUNT + " (gezahlt|gesendet|überwiesen|gegeben)",
        "-;^You (paid|sent) \\S+ " + AMOUNT,
        "-;^Du hast .*für " + AMOUNT + " gekauft",
        "-;^You bought .* for " + AMOUNT,
        "-;^(Du hast|You) .*[Oo]rder.* (für|for) " + AMOUNT + " (erstellt|created)");

    @Override
    public void onInitializeClient() {
        load();
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) handle(message.getString());
        });
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("hugomoney", "hud"),
            (graphics, delta) -> draw(graphics));
    }

    private void handle(String raw) {
        String text = raw.replaceAll("§.", "").trim();
        // Server-Prefix wie "HugoSMP » " oder "[Shop] " entfernen
        text = text.replaceFirst("^(\\[[^\\]]*\\]\\s*|\\S+\\s*[»|]\\s*)", "");
        for (Rule rule : rules) {
            Matcher m = rule.pattern().matcher(text);
            if (!m.find()) continue;
            // Der Betrag ist die Gruppe, die mit einer Ziffer beginnt
            for (int i = 1; i <= m.groupCount(); i++) {
                String g = m.group(i);
                if (g == null || g.isEmpty() || !Character.isDigit(g.charAt(0))) continue;
                BigDecimal value = parse(g);
                if (value == null) return;
                if (rule.sign() < 0) value = value.negate();
                newDay();
                today = today.add(value);
                total = total.add(value);
                save();
                return;
            }
        }
    }

    private static BigDecimal parse(String s) {
        s = s.replace(" ", "").toLowerCase(Locale.ROOT).replaceAll("[.,]$", "");
        int zeros = s.endsWith("k") ? 3 : s.endsWith("m") ? 6 : s.endsWith("b") ? 9 : 0;
        if (zeros > 0) s = s.substring(0, s.length() - 1);
        if (zeros == 0 && s.matches("\\d{1,3}([.,]\\d{3})+")) {
            s = s.replaceAll("[.,]", "");
        } else {
            int last = Math.max(s.lastIndexOf('.'), s.lastIndexOf(','));
            if (last >= 0) s = s.substring(0, last).replaceAll("[.,]", "") + "." + s.substring(last + 1);
        }
        try {
            return new BigDecimal(s).movePointRight(zeros);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void newDay() {
        String now = LocalDate.now().toString();
        if (!now.equals(date)) {
            date = now;
            today = BigDecimal.ZERO;
            save();
        }
    }

    private void draw(GuiGraphicsExtractor g) {
        newDay();
        line(g, "Heute: ", today, g.guiHeight() - 24);
        line(g, "Alltime: ", total, g.guiHeight() - 12);
    }

    private void line(GuiGraphicsExtractor g, String label, BigDecimal v, int y) {
        var font = Minecraft.getInstance().font;
        String text = label + String.format(Locale.GERMANY, "%,.0f$", v);
        int color = v.signum() > 0 ? 0xFF55FF55 : v.signum() < 0 ? 0xFFFF5555 : 0xFFFFFFFF;
        g.text(font, text, g.guiWidth() - font.width(text) - 4, y, color, true);
    }

    private void load() {
        try {
            if (!Files.exists(patterns)) Files.writeString(patterns, DEFAULTS);
            for (String l : Files.readAllLines(patterns)) {
                if (l.length() < 3 || l.startsWith("#")) continue;
                rules.add(new Rule(l.charAt(0) == '-' ? -1 : 1, Pattern.compile(l.substring(2))));
            }
            if (Files.exists(data)) {
                Properties p = new Properties();
                try (var in = Files.newInputStream(data)) { p.load(in); }
                date = p.getProperty("date", date);
                today = new BigDecimal(p.getProperty("today", "0"));
                total = new BigDecimal(p.getProperty("total", "0"));
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("[hugomoney] Laden fehlgeschlagen: " + e);
        }
    }

    private void save() {
        Properties p = new Properties();
        p.setProperty("date", date);
        p.setProperty("today", today.toPlainString());
        p.setProperty("total", total.toPlainString());
        try (var out = Files.newOutputStream(data)) {
            p.store(out, null);
        } catch (IOException e) {
            System.err.println("[hugomoney] Speichern fehlgeschlagen: " + e);
        }
    }
}
