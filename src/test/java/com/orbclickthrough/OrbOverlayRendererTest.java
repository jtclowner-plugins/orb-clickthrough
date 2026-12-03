package com.orbclickthrough;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import net.runelite.api.Client;
import net.runelite.client.ui.overlay.Overlay;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class OrbOverlayRendererTest
{
    @Test
    public void fadingCompassRegionPreservesAdjacentMinimapArtworkAndCallerTransform()
    {
        Client client = mock(Client.class);
        when(client.getCanvasWidth()).thenReturn(120);
        when(client.getCanvasHeight()).thenReturn(80);
        OrbOverlayRenderer renderer = new OrbOverlayRenderer(client);
        Overlay drawing = new Overlay()
        {
            @Override public Dimension render(Graphics2D graphics)
            {
                graphics.setComposite(java.awt.AlphaComposite.SrcOver);
                graphics.setColor(Color.BLUE);
                graphics.fillRect(0, 0, 80, 40);
                return null;
            }
        };
        BufferedImage output = new BufferedImage(120, 80, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = output.createGraphics();
        graphics.translate(10, 10);
        graphics.scale(1.25, 1.25);
        graphics.clipRect(0, 0, 70, 40);
        java.awt.geom.AffineTransform transform = graphics.getTransform();
        renderer.renderRegion(drawing, graphics, new java.awt.Rectangle(0, 0, 20, 40), .2f);
        assertEquals(transform, graphics.getTransform());
        assertEquals(51, output.getRGB(15, 20) >>> 24);
        assertEquals(255, output.getRGB(45, 20) >>> 24);
        assertEquals(0, output.getRGB(110, 20) >>> 24);
        graphics.dispose();
    }

    @Test
    public void childContextsTextImagesAndShapesFadeWithoutLeavingPixelsFromPreviousOverlay()
    {
        Client client = mock(Client.class);
        when(client.getCanvasWidth()).thenReturn(300);
        when(client.getCanvasHeight()).thenReturn(200);
        OrbOverlayRenderer renderer = new OrbOverlayRenderer(client);
        BufferedImage icon = new BufferedImage(15, 15, BufferedImage.TYPE_INT_ARGB);
        Graphics2D iconGraphics = icon.createGraphics();
        iconGraphics.setColor(Color.RED);
        iconGraphics.fillRect(0, 0, 15, 15);
        iconGraphics.dispose();
        Overlay drawing = new Overlay()
        {
            @Override public Dimension render(Graphics2D graphics)
            {
                Graphics2D child = (Graphics2D) graphics.create();
                child.translate(60, 30);
                child.rotate(.2);
                child.setClip(null);
                child.setColor(Color.BLUE);
                child.fillOval(20, 10, 30, 30);
                child.drawString("Floating text", 25.5f, 75.5f);
                child.drawLine(90, 80, 120, 90);
                child.drawImage(icon, 90, 15, null);
                child.dispose();
                return null;
            }
        };
        BufferedImage reference = new BufferedImage(300, 200, BufferedImage.TYPE_INT_ARGB);
        Graphics2D normal = reference.createGraphics();
        drawing.render(normal);
        normal.dispose();
        BufferedImage actual = new BufferedImage(300, 200, BufferedImage.TYPE_INT_ARGB);
        Graphics2D faded = actual.createGraphics();
        renderer.render(drawing, faded, "prayer", .5f, 1f, 1f);
        faded.dispose();
        boolean painted = false;
        for (int y = 0; y < 200; y++)
            for (int x = 0; x < 300; x++)
            {
                int expectedAlpha = Math.round((reference.getRGB(x, y) >>> 24) * .5f);
                assertEquals("pixel " + x + "," + y, expectedAlpha, actual.getRGB(x, y) >>> 24);
                painted |= expectedAlpha != 0;
            }
        assertTrue(painted);
        Overlay different = new Overlay()
        {
            @Override public Dimension render(Graphics2D graphics)
            {
                graphics.setColor(Color.GREEN);
                graphics.fillRect(250, 170, 10, 10);
                return null;
            }
        };
        BufferedImage next = new BufferedImage(300, 200, BufferedImage.TYPE_INT_ARGB);
        Graphics2D nextGraphics = next.createGraphics();
        renderer.render(different, nextGraphics, "special", .5f, 1f, 1f);
        nextGraphics.dispose();
        for (int y = 0; y < 200; y++)
            for (int x = 0; x < 300; x++)
                assertEquals(x >= 250 && x < 260 && y >= 170 && y < 180 ? 128 : 0, next.getRGB(x, y) >>> 24);
    }
}
