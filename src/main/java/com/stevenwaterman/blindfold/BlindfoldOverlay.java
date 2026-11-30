package com.stevenwaterman.blindfold;

import java.awt.Dimension;
import java.awt.Graphics2D;
import java.util.Arrays;
import java.util.List;
import javax.inject.Inject;
import net.runelite.api.BufferProvider;
import net.runelite.api.Client;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

/**
 * Hides the game interface and RuneLite's overlays independently.
 *
 * Everything 2D (game widgets and RuneLite overlays alike) is drawn into one
 * buffer, in this order:
 *
 *   P0 | ABOVE_SCENE overlays, overheads, UNDER_WIDGETS overlays | P1
 *      | game widgets (ABOVE_WIDGETS overlays drawn among them)   | P2
 *      | ALWAYS_ON_TOP overlays (e.g. screen markers)             | P3
 *
 * Clearing the whole buffer at the end (the old approach) can only hide both
 * together. Instead, the four overlays below sit at P0-P3, snapshot the buffer,
 * and restore an earlier snapshot to cut out just the widgets or just the
 * overlays. Overheads (hitsplats, HP bars) count as overlays here, since they
 * are drawn between them. Non-dynamic panels (info boxes etc.) are drawn after
 * P1/P3, so they follow the UI toggle rather than the overlay toggle.
 */
public class BlindfoldOverlay
{
	@Inject
	private Client client;

	@Inject
	private BlindfoldPluginConfig config;

	private int[] sceneOnly;
	private int[] beforeWidgets;
	private int[] withWidgets;

	// Dynamic overlays draw in ascending priority within a layer
	final List<Overlay> overlays = List.of(
		new Step(OverlayLayer.ABOVE_SCENE, -Float.MAX_VALUE, this::p0),
		new Step(OverlayLayer.UNDER_WIDGETS, Float.MAX_VALUE, this::p1),
		new Step(OverlayLayer.ALWAYS_ON_TOP, -Float.MAX_VALUE, this::p2),
		new Step(OverlayLayer.ALWAYS_ON_TOP, Float.MAX_VALUE, this::p3)
	);

	private boolean onlyOverlaysHidden()
	{
		return config.enableUi() && !config.enableRuneLiteObjects();
	}

	private boolean onlyUiHidden()
	{
		return !config.enableUi() && config.enableRuneLiteObjects();
	}

	private void p0(int[] pixels)
	{
		if (onlyOverlaysHidden())
			sceneOnly = copy(pixels, sceneOnly);
	}

	private void p1(int[] pixels)
	{
		if (onlyUiHidden())
			beforeWidgets = copy(pixels, beforeWidgets);
		else if (onlyOverlaysHidden())
			restoreViewport(sceneOnly, pixels);
	}

	private void p2(int[] pixels)
	{
		if (onlyUiHidden())
		{
			Arrays.fill(pixels, 0);
			restoreViewport(beforeWidgets, pixels);
		}
		else if (onlyOverlaysHidden())
			withWidgets = copy(pixels, withWidgets);
	}

	private void p3(int[] pixels)
	{
		if (!config.enableUi() && !config.enableRuneLiteObjects())
			Arrays.fill(pixels, 0);
		else if (onlyOverlaysHidden() && withWidgets != null && withWidgets.length == pixels.length)
			System.arraycopy(withWidgets, 0, pixels, 0, pixels.length);
	}

	private static int[] copy(int[] pixels, int[] into)
	{
		if (into == null || into.length != pixels.length)
			into = new int[pixels.length];
		System.arraycopy(pixels, 0, into, 0, pixels.length);
		return into;
	}

	// Viewport only: before widgets are drawn, the area outside it (fixed mode)
	// still holds the previous frame, which would leave trails.
	private void restoreViewport(int[] from, int[] pixels)
	{
		if (from == null || from.length != pixels.length)
			return;

		BufferProvider buffer = client.getBufferProvider();
		int width = buffer.getWidth();
		int x = client.getViewportXOffset();
		int y = client.getViewportYOffset();
		int w = Math.min(client.getViewportWidth(), width - x);
		int h = Math.min(client.getViewportHeight(), buffer.getHeight() - y);
		for (int row = y; row < y + h; row++)
		{
			int i = row * width + x;
			System.arraycopy(from, i, pixels, i, w);
		}
	}

	private class Step extends Overlay
	{
		private final java.util.function.Consumer<int[]> action;

		Step(OverlayLayer layer, float priority, java.util.function.Consumer<int[]> action)
		{
			this.action = action;
			setPosition(OverlayPosition.DYNAMIC);
			setLayer(layer);
			setPriority(priority);
		}

		@Override
		public Dimension render(Graphics2D g)
		{
			if (client.isGpu())
				action.accept(client.getBufferProvider().getPixels());
			return null;
		}
	}
}
