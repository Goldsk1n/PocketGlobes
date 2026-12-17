package com.goldskinmc.pocketglobes.common;

import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;

/**
 * Long tooltip hints in lines of a readable width (owner, Dec 17: the clock and compass hint ran off the screen; the game
 * does not wrap tooltip lines). Broken between words, in any language.
 */
public final class TooltipLines {
	/** About the width of the game's own longest tooltip lines, in characters. */
	private static final int WIDTH = 40;

	private TooltipLines() {
	}

	public static void wrap(Consumer<Component> out, String key, ChatFormatting style) {
		String text = Component.translatable(key).getString();
		StringBuilder line = new StringBuilder();
		for (String word : text.split(" ")) {
			if (line.length() > 0 && line.length() + 1 + word.length() > WIDTH) {
				out.accept(Component.literal(line.toString()).withStyle(style));
				line.setLength(0);
			}
			if (line.length() > 0) {
				line.append(' ');
			}
			line.append(word);
		}
		if (line.length() > 0) {
			out.accept(Component.literal(line.toString()).withStyle(style));
		}
	}
}
