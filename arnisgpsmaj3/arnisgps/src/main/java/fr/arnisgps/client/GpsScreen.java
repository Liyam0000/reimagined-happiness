package fr.arnisgps.client;

import fr.arnisgps.geo.GeoMapper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import fr.arnisgps.geo.GeoMath;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

import java.util.Locale;

/** Grande carte interactive : glisser = déplacer, molette = zoom, clic droit = copier les coordonnées. */
public class GpsScreen extends Screen {
    private static int lastZoom = 16;
    private final MapView view = new MapView();
    private Button clearBtn;
    private EditBox searchBox;
    private boolean follow = true;
    private Component toast;
    private long toastUntil;

    public GpsScreen() {
        super(Component.translatable("screen.arnisgps.title"));
        view.zoom = lastZoom;
    }

    @Override
    protected void init() {
        addRenderableWidget(Button.builder(Component.translatable("button.arnisgps.recenter"), b -> follow = true)
                .bounds(width - 86, height - 26, 80, 20).build());
        searchBox = new EditBox(font, width - 206, 6, 170, 18, Component.translatable("gui.arnisgps.search"));
        searchBox.setHint(Component.translatable("gui.arnisgps.search_hint"));
        searchBox.setMaxLength(100);
        addRenderableWidget(searchBox);
        addRenderableWidget(Button.builder(Component.translatable("button.arnisgps.go"), b -> doSearch())
                .bounds(width - 32, 5, 26, 20).build());
        clearBtn = addRenderableWidget(Button.builder(Component.translatable("button.arnisgps.clear_dest"), b -> ArnisGpsClient.clearDestination())
                .bounds(width - 146, height - 26, 56, 20).build());
        addRenderableWidget(Button.builder(Component.literal("+"), b -> zoomBy(1, width / 2.0, height / 2.0))
                .bounds(width - 26, height - 76, 20, 20).build());
        addRenderableWidget(Button.builder(Component.literal("-"), b -> zoomBy(-1, width / 2.0, height / 2.0))
                .bounds(width - 26, height - 51, 20, 20).build());
    }

    private void doSearch() {
        GeoMapper m = ArnisGpsClient.mapper();
        if (m != null) GeoSearch.INSTANCE.search(searchBox.getValue(), m);
    }

    private void showToast(Component c) {
        toast = c;
        toastUntil = System.currentTimeMillis() + 3000;
    }

    private void zoomBy(int d, double mx, double my) {
        if (follow) { mx = width / 2.0; my = height / 2.0; }
        view.zoomAt(view.zoom + d, mx, my);
        lastZoom = view.zoom;
    }

    private static String f(double v) { return String.format(Locale.ROOT, "%.6f", v); }

    @Override
    public void render(GuiGraphics gg, int mx, int my, float pt) {
        LocalPlayer p = minecraft.player;
        GeoMapper m = ArnisGpsClient.mapper();
        if (p == null || m == null) { super.render(gg, mx, my, pt); return; }

        Vec3 pos = p.getPosition(pt);
        double plat = m.lat(pos.z), plon = m.lon(pos.x);
        if (follow) { view.centerLat = plat; view.centerLon = plon; }

        view.setBounds(0, 0, width, height);
        view.draw(gg, m);
        if (ArnisGpsClient.hasDestination()) {
            double dxs = view.screenX(ArnisGpsClient.destLon()), dys = view.screenY(ArnisGpsClient.destLat());
            if (dxs > -20 && dxs < width + 20 && dys > -20 && dys < height + 20) {
                GpsDraw.pin(gg, dxs, dys, 0xFF5A5F);
            }
        }
        GpsDraw.playerMarker(gg, view.screenX(plon), view.screenY(plat), p.getYRot(), 0f);
        clearBtn.visible = ArnisGpsClient.hasDestination();

        GeoSearch.Result found = GeoSearch.INSTANCE.takeResult();
        if (found != null) {
            ArnisGpsClient.setDestination(found.lat(), found.lon());
            follow = false;
            view.centerLat = found.lat();
            view.centerLon = found.lon();
            showToast(Component.translatable("gui.arnisgps.found", found.name()));
        } else if (GeoSearch.INSTANCE.takeFailed()) {
            showToast(Component.translatable("gui.arnisgps.not_found"));
        }

        gg.fill(0, 0, width, 46, 0xAA000000);
        if (ArnisGpsClient.hasDestination()) {
            RouteManager rm = RouteManager.INSTANCE;
            String info = rm.ready()
                    ? Component.translatable("gui.arnisgps.route_distance", GeoMath.formatDistance(rm.remainingMeters())).getString()
                        + (rm.remainingSeconds() > 0 ? " \u00B7 " + GeoMath.formatDuration(rm.remainingSeconds()) : "")
                        + " \u00B7 " + ArnisGpsClient.routeMode().label
                    : rm.status() == RouteManager.Status.LOADING
                        ? Component.translatable("gui.arnisgps.route_loading").getString()
                        : Component.translatable("gui.arnisgps.dest_direct", GeoMath.formatDistance(
                            GeoMath.haversine(plat, plon, ArnisGpsClient.destLat(), ArnisGpsClient.destLon()))).getString();
            gg.drawString(font, info, width - 206, 30, 0xFF7FB2FF);
        }
        gg.drawString(font, Component.translatable("gui.arnisgps.position", f(plat), f(plon)), 6, 5, 0xFFFFFFFF);
        gg.drawString(font, Component.translatable("gui.arnisgps.mc",
                String.valueOf(Mth.floor(pos.x)), String.valueOf(Mth.floor(pos.y)), String.valueOf(Mth.floor(pos.z))), 6, 16, 0xFFCCCCCC);
        if (!m.inBounds(pos.x, pos.z)) {
            gg.drawString(font, Component.translatable("gui.arnisgps.outside"), 6, 27, 0xFFFF6666);
        }
        double clat = view.latAt(my), clon = view.lonAt(mx);
        gg.drawString(font, Component.translatable("gui.arnisgps.cursor", f(clat), f(clon),
                String.valueOf(Mth.floor(m.x(clon))), String.valueOf(Mth.floor(m.z(clat)))), 6, 36, 0xFF9AD1FF);

        gg.fill(0, height - 14, width - 152, height, 0x99000000);
        gg.drawString(font, Component.translatable("gui.arnisgps.help"), 4, height - 11, 0xFFAAAAAA);
        gg.drawString(font, "\u00A9 OpenStreetMap contributors" + (ArnisGpsClient.style() == MapStyle.OSM ? "" : " \u00A9 CARTO"),
                width / 2 - 20, height - 11, 0xFFAAAAAA);

        if (toast != null && System.currentTimeMillis() < toastUntil) {
            gg.drawCenteredString(font, toast, width / 2, 52, 0xFF7CFC00);
        }
        super.render(gg, mx, my, pt);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (super.mouseDragged(mx, my, button, dx, dy)) return true;
        if (button == 0) {
            follow = false;
            view.panByGui(dx, dy);
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double delta) {
        if (delta != 0) zoomBy(delta > 0 ? 1 : -1, mx, my);
        return true;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (super.mouseClicked(mx, my, button)) return true;
        if (button == 1) {
            GeoMapper m = ArnisGpsClient.mapper();
            if (m != null && Screen.hasShiftDown()) {
                ArnisGpsClient.setDestination(view.latAt(my), view.lonAt(mx));
                toast = Component.translatable("gui.arnisgps.dest_set");
                toastUntil = System.currentTimeMillis() + 2500;
            } else if (m != null) {
                String s = f(view.latAt(my)) + ", " + f(view.lonAt(mx));
                minecraft.keyboardHandler.setClipboard(s);
                toast = Component.translatable("gui.arnisgps.copied", s);
                toastUntil = System.currentTimeMillis() + 2500;
            }
            return true;
        }
        return false;
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (searchBox != null && searchBox.isFocused()) {
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) { doSearch(); return true; }
            if (key == GLFW.GLFW_KEY_ESCAPE) { onClose(); return true; }
            return super.keyPressed(key, scan, mods); // on tape : M, C, +, - ne doivent pas agir
        }
        if (ArnisGpsClient.OPEN_MAP.matches(key, scan)) { onClose(); return true; }
        if (key == GLFW.GLFW_KEY_C || key == GLFW.GLFW_KEY_SPACE) { follow = true; return true; }
        if (key == GLFW.GLFW_KEY_KP_ADD || key == GLFW.GLFW_KEY_EQUAL) { zoomBy(1, width / 2.0, height / 2.0); return true; }
        if (key == GLFW.GLFW_KEY_KP_SUBTRACT || key == GLFW.GLFW_KEY_MINUS) { zoomBy(-1, width / 2.0, height / 2.0); return true; }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void removed() {
        TileManager.INSTANCE.trim(24); // libère la VRAM quand la grande carte est fermée
    }
}
