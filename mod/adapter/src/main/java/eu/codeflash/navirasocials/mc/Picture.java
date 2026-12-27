package eu.codeflash.navirasocials.mc;

import com.mojang.blaze3d.platform.NativeImage;
//#if MC < 12102
import com.mojang.blaze3d.systems.RenderSystem;
//#endif
import eu.codeflash.navirasocials.ui.Surface;
import net.minecraft.client.Minecraft;
//#if MC >= 260400
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
//#else
import net.minecraft.client.renderer.texture.DynamicTexture;
//#endif
//#if MC >= 12106 && MC < 260400
import net.minecraft.client.renderer.RenderPipelines;
//#endif
//#if MC >= 12102 && MC < 12106
import net.minecraft.client.renderer.RenderType;
//#endif
//#if MC >= 12111
import net.minecraft.resources.Identifier;
//#else
import net.minecraft.resources.ResourceLocation;
//#endif

/** Bringt ein fertig gezeichnetes Bild als Textur auf den Bildschirm. */
final class Picture {
	private static int counter;

	//#if MC >= 12111
	private Identifier texture;

	static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath("navirasocials", path);
	}
	//#else
	private ResourceLocation texture;

	static ResourceLocation id(String path) {
		return ResourceLocation.fromNamespaceAndPath("navirasocials", path);
	}
	//#endif
	//#if MC >= 260400
	private TextureResources resources;
	//#endif
	private long version = -1;

	//#if MC >= 260000
	void draw(net.minecraft.client.gui.GuiGraphicsExtractor g, Surface s) {
	//#else
	void draw(net.minecraft.client.gui.GuiGraphics g, Surface s) {
	//#endif
		if (s.version != version) {
			upload(s);
			version = s.version;
		}
		int w = s.width;
		int h = s.height;
		//#if MC >= 12106
		g.pose().pushMatrix();
		g.pose().scale(s.zoom, s.zoom);
		//#endif
		//#if MC >= 12102 && MC < 12106
		g.pose().pushPose();
		g.pose().scale(s.zoom, s.zoom, 1f);
		//#endif
		//#if MC >= 260400
		g.blit(GuiPipeline.TEXTURED, texture, s.x, s.y, 0f, 0f, w, h, w, h);
		//#elif MC >= 12106
		g.blit(RenderPipelines.GUI_TEXTURED, texture, s.x, s.y, 0f, 0f, w, h, w, h);
		//#elif MC >= 12102
		g.blit(RenderType::guiTextured, texture, s.x, s.y, 0f, 0f, w, h, w, h);
		//#else
		g.pose().pushPose();
		g.pose().translate(0f, 0f, 500f); // über Gegenstände in Inventaren
		g.pose().scale(s.zoom, s.zoom, 1f);
		RenderSystem.enableBlend();
		RenderSystem.defaultBlendFunc();
		g.blit(texture, s.x, s.y, 0f, 0f, w, h, w, h);
		RenderSystem.disableBlend();
		g.pose().popPose();
		//#endif
		//#if MC >= 12106
		g.pose().popMatrix();
		//#endif
		//#if MC >= 12102 && MC < 12106
		g.pose().popPose();
		//#endif
	}

	private void upload(Surface s) {
		release();
		int w = s.pixelWidth;
		int h = s.pixelHeight;
		NativeImage image = new NativeImage(NativeImage.Format.RGBA, w, h, false);
		int[] argb = s.pixels;
		for (int y = 0, i = 0; y < h; y++) {
			for (int x = 0; x < w; x++, i++) {
				int c = argb[i];
				//#if MC >= 12102 && MC < 12111
				image.setPixel(x, y, c);
				//#else
				int abgr = c & 0xFF00FF00 | (c & 0xFF) << 16 | c >> 16 & 0xFF;
				//#if MC < 12102
				image.setPixelRGBA(x, y, abgr);
				//#else
				image.setPixelABGR(x, y, abgr);
				//#endif
				//#endif
			}
		}
		texture = id("dynamic/" + counter++);
		//#if MC >= 260400
		String name = "NaviraSOCIALS " + counter;
		try (image) {
			resources = TextureResources.from2dImage(() -> name, image);
		}
		Minecraft.getInstance().getTextureManager().registerProvider(texture, new ExternalTextureProvider(resources));
		//#elif MC >= 12105
		Minecraft.getInstance().getTextureManager().register(texture, new DynamicTexture(() -> "NaviraSOCIALS", image));
		//#else
		Minecraft.getInstance().getTextureManager().register(texture, new DynamicTexture(image));
		//#endif
	}

	void release() {
		if (texture == null) return;
		Minecraft.getInstance().getTextureManager().release(texture);
		//#if MC >= 260400
		resources.close();
		resources = null;
		//#endif
		texture = null;
		version = -1;
	}
}
