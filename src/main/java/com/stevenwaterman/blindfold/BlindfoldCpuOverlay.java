package com.stevenwaterman.blindfold;

import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.inject.Inject;
import net.runelite.api.Actor;
import net.runelite.api.BufferProvider;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Model;
import net.runelite.api.NPC;
import net.runelite.api.Perspective;
import net.runelite.api.Player;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

/**
 * Blindfold for the non-GPU (CPU) renderer.
 *
 * Runs in the ABOVE_SCENE layer, after the client has drawn the 3D view and
 * before any other overlay (lowest priority), so tile markers and other overlays
 * still draw on top. Every viewport pixel not covered by a kept actor's model
 * is set to black, straight in the client's pixel buffer.
 */
public class BlindfoldCpuOverlay extends Overlay
{
	private final Client client;
	private final BlindfoldPluginConfig config;

	// Reused between frames.
	private BufferedImage mask;
	private byte[] maskData;
	private int[] projX = new int[0];
	private int[] projY = new int[0];
	private final int[] triX = new int[3];
	private final int[] triY = new int[3];

	@Inject
	public BlindfoldCpuOverlay(Client client, BlindfoldPluginConfig config)
	{
		this.client = client;
		this.config = config;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_SCENE);
		setPriority(-1000f); // draw before every other scene overlay
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (client.isGpu() || client.getGameState() != GameState.LOGGED_IN)
		{
			return null;
		}
		// The CPU renderer cannot draw terrain without scenery or the reverse,
		// so the world is shown only when both are on.
		if (config.enableTerrain() && config.enableScenery())
		{
			return null;
		}

		BufferProvider bp = client.getBufferProvider();
		if (bp == null)
		{
			return null;
		}
		int[] pixels = bp.getPixels();
		int bw = bp.getWidth();
		int bh = bp.getHeight();

		int vx = Math.max(0, client.getViewportXOffset());
		int vy = Math.max(0, client.getViewportYOffset());
		int vw = Math.min(client.getViewportWidth(), bw - vx);
		int vh = Math.min(client.getViewportHeight(), bh - vy);
		if (vw <= 0 || vh <= 0)
		{
			return null;
		}

		ensureMask(vw, vh);
		Arrays.fill(maskData, 0, vw * vh, (byte) 0);

		Graphics2D mg = mask.createGraphics();
		int[] bounds = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
		try
		{
			mg.setColor(java.awt.Color.WHITE);
			mg.translate(-vx, -vy);
			for (Actor actor : actorsToKeep())
			{
				drawActorMask(mg, actor, bounds);
			}
		}
		finally
		{
			mg.dispose();
		}

		// Clip the mask's bounds to the viewport (viewport-relative).
		int minX = Math.max(0, bounds[0] - vx);
		int minY = Math.max(0, bounds[1] - vy);
		int maxX = Math.min(vw - 1, bounds[2] - vx);
		int maxY = Math.min(vh - 1, bounds[3] - vy);
		boolean anyMask = minX <= maxX && minY <= maxY;

		for (int y = 0; y < vh; y++)
		{
			int row = (vy + y) * bw + vx;
			if (!anyMask || y < minY || y > maxY)
			{
				Arrays.fill(pixels, row, row + vw, 0);
				continue;
			}
			if (minX > 0)
			{
				Arrays.fill(pixels, row, row + minX, 0);
			}
			int mrow = y * vw;
			for (int x = minX; x <= maxX; x++)
			{
				if (maskData[mrow + x] == 0)
				{
					pixels[row + x] = 0;
				}
			}
			if (maxX < vw - 1)
			{
				Arrays.fill(pixels, row + maxX + 1, row + vw, 0);
			}
		}
		return null;
	}

	private List<Actor> actorsToKeep()
	{
		List<Actor> keep = new ArrayList<>();
		Player me = client.getLocalPlayer();
		if (me != null)
		{
			keep.add(me);
		}
		if (config.enableEntities())
		{
			List<WorldView> views = new ArrayList<>();
			WorldView top = client.getTopLevelWorldView();
			if (top != null)
			{
				views.add(top);
			}
			if (me != null && me.getWorldView() != null && me.getWorldView() != top)
			{
				views.add(me.getWorldView());
			}
			for (WorldView wv : views)
			{
				for (Player p : wv.players())
				{
					if (p != null && p != me)
					{
						keep.add(p);
					}
				}
				for (NPC n : wv.npcs())
				{
					if (n != null)
					{
						keep.add(n);
					}
				}
			}
		}
		return keep;
	}

	/**
	 * Projects the actor's model the same way RuneLite's ModelOutlineRenderer does
	 * and fills every visible triangle into the mask (canvas coordinates).
	 */
	private void drawActorMask(Graphics2D mg, Actor actor, int[] bounds)
	{
		LocalPoint lp = actor.getLocalLocation();
		WorldView wv = actor.getWorldView();
		if (lp == null || wv == null)
		{
			return;
		}
		Model model = actor.getModel();
		if (model == null)
		{
			return;
		}

		int count = model.getVerticesCount();
		if (projX.length < count)
		{
			projX = new int[count];
			projY = new int[count];
		}

		int z = Perspective.getFootprintTileHeight(client, lp, wv.getPlane(), actor.getFootprintSize())
			- actor.getAnimationHeightOffset();
		Perspective.modelToCanvas(client, wv, count, lp.getX(), lp.getY(), z, actor.getCurrentOrientation(),
			model.getVerticesX(), model.getVerticesZ(), model.getVerticesY(), projX, projY);

		int faces = model.getFaceCount();
		int[] i1 = model.getFaceIndices1();
		int[] i2 = model.getFaceIndices2();
		int[] i3 = model.getFaceIndices3();
		int[] colors3 = model.getFaceColors3();
		byte[] alpha = model.getFaceTransparencies();

		for (int f = 0; f < faces; f++)
		{
			if (colors3 != null && colors3[f] == -2)
			{
				continue; // face not drawn by the client
			}
			if (alpha != null && (alpha[f] & 0xFF) >= 254)
			{
				continue; // fully transparent face
			}
			int a = i1[f], b = i2[f], c = i3[f];
			if (projX[a] == Integer.MIN_VALUE || projX[b] == Integer.MIN_VALUE || projX[c] == Integer.MIN_VALUE)
			{
				continue; // behind the camera
			}
			triX[0] = projX[a];
			triX[1] = projX[b];
			triX[2] = projX[c];
			triY[0] = projY[a];
			triY[1] = projY[b];
			triY[2] = projY[c];
			mg.fillPolygon(triX, triY, 3);
			for (int k = 0; k < 3; k++)
			{
				bounds[0] = Math.min(bounds[0], triX[k]);
				bounds[1] = Math.min(bounds[1], triY[k]);
				bounds[2] = Math.max(bounds[2], triX[k] + 1);
				bounds[3] = Math.max(bounds[3], triY[k] + 1);
			}
		}
	}

	private void ensureMask(int w, int h)
	{
		if (mask == null || mask.getWidth() != w || mask.getHeight() != h)
		{
			mask = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
			maskData = ((DataBufferByte) mask.getRaster().getDataBuffer()).getData();
		}
	}
}
