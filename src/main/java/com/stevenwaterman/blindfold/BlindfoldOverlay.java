package com.stevenwaterman.blindfold;

import java.awt.Dimension;
import java.awt.Graphics2D;
import java.util.Arrays;
import javax.inject.Inject;
import net.runelite.api.BufferProvider;
import net.runelite.api.Client;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

/**
 * Hides the game interface without hiding RuneLite's in-world overlays.
 *
 * Everything 2D (game widgets and RuneLite overlays alike) is drawn into one
 * buffer, in this order: ABOVE_SCENE overlays, overheads, UNDER_WIDGETS overlays,
 * game widgets, ABOVE_WIDGETS overlays, ALWAYS_ON_TOP overlays. The old approach
 * cleared the whole buffer at ALWAYS_ON_TOP, which also erased highlights
 * (agility, NPC/object markers) and screen markers.
 *
 * Instead, {@link #snapshotOverlay} copies the buffer just before the widgets are
 * drawn, and this overlay restores that copy as the first ALWAYS_ON_TOP overlay.
 * Net effect: only the widgets (and anything drawn among them) disappear; overlays
 * drawn before them and ALWAYS_ON_TOP overlays (e.g. screen markers) survive.
 * Non-dynamic UNDER_WIDGETS/ABOVE_WIDGETS overlays (info panels) are still hidden
 * as UI, since they are drawn after the snapshot.
 */
public class BlindfoldOverlay extends Overlay
{
	@Inject
	private Client client;

	@Inject
	private BlindfoldPluginConfig config;

	private int[] snapshot;

	final Overlay snapshotOverlay = new BlindfoldSnapshotOverlay();

	public BlindfoldOverlay()
	{
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ALWAYS_ON_TOP);
		// Dynamic overlays draw in ascending priority: go first so other
		// ALWAYS_ON_TOP overlays draw over the restored frame
		setPriority(-1f);
	}

	private boolean hidingUi()
	{
		return client.isGpu() && !config.enableUi();
	}

	@Override
	public Dimension render(Graphics2D g)
	{
		if (!hidingUi())
		{
			return null;
		}

		BufferProvider buffer = client.getBufferProvider();
		int[] pixels = buffer.getPixels();
		Arrays.fill(pixels, 0);

		if (snapshot == null || snapshot.length != pixels.length)
		{
			return null;
		}

		// Restore only the viewport. Outside it (fixed mode) the pre-widget buffer
		// still holds the previous frame, which would leave trails.
		int width = buffer.getWidth();
		int x = client.getViewportXOffset();
		int y = client.getViewportYOffset();
		int w = Math.min(client.getViewportWidth(), width - x);
		int h = Math.min(client.getViewportHeight(), buffer.getHeight() - y);
		for (int row = y; row < y + h; row++)
		{
			int i = row * width + x;
			System.arraycopy(snapshot, i, pixels, i, w);
		}
		return null;
	}

	private class BlindfoldSnapshotOverlay extends Overlay
	{
		BlindfoldSnapshotOverlay()
		{
			setPosition(OverlayPosition.DYNAMIC);
			setLayer(OverlayLayer.UNDER_WIDGETS);
			// Last dynamic UNDER_WIDGETS overlay, i.e. right before widgets draw
			setPriority(Float.MAX_VALUE);
		}

		@Override
		public Dimension render(Graphics2D g)
		{
			if (hidingUi())
			{
				int[] pixels = client.getBufferProvider().getPixels();
				if (snapshot == null || snapshot.length != pixels.length)
				{
					snapshot = new int[pixels.length];
				}
				System.arraycopy(pixels, 0, snapshot, 0, pixels.length);
			}
			return null;
		}
	}
}
