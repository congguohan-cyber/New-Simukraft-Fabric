package common.cn.nsimu.simukraft.fabric;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

/** A screen owns the texture and releases it on removal or resize. */
final class CityMapTexture implements AutoCloseable {
    private final Identifier id;
    private final DynamicTexture texture;
    final int side;

    CityMapTexture(String name, int side) {
        this.side = side;
        id = Identifier.fromNamespaceAndPath("simukraft", name);
        texture = new DynamicTexture(name, side, side, true);
        Minecraft.getInstance().getTextureManager().register(id, texture);
    }

    void upload(int[] pixels) {
        var image = texture.getPixels();
        for (int y = 0; y < side; y++) {
            for (int x = 0; x < side; x++) image.setPixel(x, y, pixels[y * side + x]);
        }
        texture.upload();
    }

    void draw(GuiGraphicsExtractor graphics, int x, int y, int size) {
        graphics.blit(RenderPipelines.GUI_TEXTURED, id, x, y, 0, 0, size, size, side, side, side, side);
    }

    @Override
    public void close() {
        Minecraft.getInstance().getTextureManager().release(id);
    }
}
