package com.jiawuji.location.application;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.jiawuji.common.wx.WxAccessTokenProvider;
import com.jiawuji.location.infrastructure.LocationRepository.LocationRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 为收纳空间生成主题配色的微信小程序码（scene="loc={id}"，直达 pkg-location/detail/index）。
 * 支持与贴纸背景联动的 4 套主题色（cream / botanical / retro / berry），透明底色融入贴纸。
 */
@Service
public class LocationWxacodeService {

    private static final Logger log = LoggerFactory.getLogger(LocationWxacodeService.class);
    private static final String WXACODE_URL = "https://api.weixin.qq.com/wxa/getwxacodeunlimit";
    private static final String REDIS_PREFIX = "wx:wxacode:v2:loc:";
    private static final Duration CACHE_TTL = Duration.ofDays(7);

    private static final Map<String, ThemePalette> PALETTES = Map.of(
            "cream", new ThemePalette(new Color(0x9E, 0x4E, 0x2E), new Color(0xC8, 0x66, 0x3E), new Color(0xFA, 0xF5, 0xEC)),
            "botanical", new ThemePalette(new Color(0x22, 0x60, 0x42), new Color(0x3D, 0x8B, 0x64), new Color(0xEF, 0xF7, 0xF2)),
            "retro", new ThemePalette(new Color(0x4E, 0x35, 0x24), new Color(0x8C, 0x62, 0x39), new Color(0xFB, 0xF6, 0xEE)),
            "berry", new ThemePalette(new Color(0x9E, 0x42, 0x48), new Color(0xC9, 0x6A, 0x6E), new Color(0xFD, 0xF2, 0xEF))
    );

    private final LocationQueryService locationQueryService;
    private final WxAccessTokenProvider tokenProvider;
    private final StringRedisTemplate redis;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    public LocationWxacodeService(LocationQueryService locationQueryService,
                                  WxAccessTokenProvider tokenProvider,
                                  StringRedisTemplate redis,
                                  ObjectMapper objectMapper) {
        this.locationQueryService = locationQueryService;
        this.tokenProvider = tokenProvider;
        this.redis = redis;
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(8))
                .build();
        this.objectMapper = objectMapper;
    }

    public WxacodeView generate(long familyId, long locationId, String theme) {
        String safeTheme = normalizeTheme(theme);
        ThemePalette palette = PALETTES.get(safeTheme);

        LocationRow row = locationQueryService.require(familyId, locationId);
        List<String> names = locationQueryService.pathNames(familyId, locationId);
        String fullPath = names.isEmpty() ? row.name() : String.join(" › ", names);

        String cacheKey = REDIS_PREFIX + locationId + ":" + safeTheme;
        String cached = readCache(cacheKey);
        if (cached != null && !cached.isBlank()) {
            return new WxacodeView(cached, row.name(), fullPath, safeTheme, false);
        }

        if (tokenProvider.isConfigured()) {
            String fetched = fetchFromWeChat(locationId, palette.primary(), true);
            if (fetched != null) {
                writeCache(cacheKey, fetched);
                return new WxacodeView(fetched, row.name(), fullPath, safeTheme, false);
            }
        }

        String artQr = generateDesignerQrPng(locationId, palette);
        return new WxacodeView(artQr, row.name(), fullPath, safeTheme, true);
    }

    private String normalizeTheme(String theme) {
        if (theme == null || theme.isBlank()) {
            return "cream";
        }
        String key = theme.trim().toLowerCase(Locale.ROOT);
        return PALETTES.containsKey(key) ? key : "cream";
    }

    private String fetchFromWeChat(long locationId, Color lineColor, boolean allowRetry) {
        String token = tokenProvider.getToken();
        if (token == null || token.isBlank()) {
            return null;
        }
        Map<String, Object> rgb = Map.of(
                "r", lineColor.getRed(),
                "g", lineColor.getGreen(),
                "b", lineColor.getBlue()
        );
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("scene", "loc=" + locationId);
        body.put("page", "pkg-location/detail/index");
        body.put("check_path", false);
        body.put("width", 360);
        body.put("auto_color", false);
        body.put("line_color", rgb);
        body.put("is_hyaline", true);

        try {
            byte[] payload = objectMapper.writeValueAsBytes(body);
            String uri = WXACODE_URL + "?access_token=" + URLEncoder.encode(token, StandardCharsets.UTF_8);
            HttpRequest request = HttpRequest.newBuilder(URI.create(uri))
                    .timeout(Duration.ofSeconds(12))
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(payload))
                    .build();
            HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() != 200) {
                log.warn("微信 getwxacodeunlimit HTTP 状态异常：status={}", response.statusCode());
                return null;
            }
            byte[] bytes = response.body();
            if (bytes == null || bytes.length == 0) {
                return null;
            }
            if (bytes.length > 8 && (bytes[0] & 0xFF) == 0x89 && bytes[1] == 0x50) {
                return "data:image/png;base64," + Base64.getEncoder().encodeToString(bytes);
            }
            String errText = new String(bytes, StandardCharsets.UTF_8);
            WxErrResponse err = parseErr(errText);
            if (allowRetry && err != null && WxAccessTokenProvider.isTokenExpiredCode(err.errcode())) {
                tokenProvider.evict();
                return fetchFromWeChat(locationId, lineColor, false);
            }
            log.warn("微信 getwxacodeunlimit 返回错误：{}", errText);
            return null;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("请求微信 getwxacodeunlimit 被中断：{}", ex.getMessage());
            return null;
        } catch (IOException | RuntimeException ex) {
            log.warn("请求微信 getwxacodeunlimit 异常：{}", ex.getMessage());
            return null;
        }
    }

    private WxErrResponse parseErr(String text) {
        try {
            return objectMapper.readValue(text, WxErrResponse.class);
        } catch (JacksonException ex) {
            return null;
        }
    }

    private String readCache(String key) {
        try {
            return redis.opsForValue().get(key);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private void writeCache(String key, String value) {
        try {
            redis.opsForValue().set(key, value, CACHE_TTL);
        } catch (RuntimeException ignored) {
            // Redis 不可用时不影响当次响应
        }
    }

    /**
     * 生成与主题色融为一体的高颜值圆点太阳码风格艺术码（透明底 + 双色射线圆点 + 居中暖屋徽章）。
     */
    private String generateDesignerQrPng(long locationId, ThemePalette palette) {
        int size = 360;
        int cx = size / 2;
        int cy = size / 2;
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

        // 外圈极淡光环托底
        g.setColor(new Color(palette.primary().getRed(), palette.primary().getGreen(),
                palette.primary().getBlue(), 16));
        g.fillOval(12, 12, size - 24, size - 24);

        // 三个太阳码定位同心圆眼（左上、右上、左下，分布在外环 135° / 45° / 225°）
        double finderRadius = 114.0;
        int[] finderAngles = {225, 315, 135};
        double[][] finderCenters = new double[3][2];
        for (int i = 0; i < finderAngles.length; i++) {
            double rad = Math.toRadians(finderAngles[i]);
            double fx = cx + finderRadius * Math.cos(rad);
            double fy = cy + finderRadius * Math.sin(rad);
            finderCenters[i][0] = fx;
            finderCenters[i][1] = fy;
            drawCircularFinder(g, fx, fy, palette);
        }

        // 放射状双色液态圆点与弧线胶囊矩阵（仿微信太阳码美学）
        long seed = locationId * 6364136223846793005L + 1442695040888963407L;
        int[] ringRadii = {66, 82, 98, 114, 130, 146, 160};
        int[] ringCounts = {20, 26, 32, 38, 44, 50, 56};

        for (int rIdx = 0; rIdx < ringRadii.length; rIdx++) {
            int radius = ringRadii[rIdx];
            int count = ringCounts[rIdx];
            for (int i = 0; i < count; i++) {
                double angle = (2.0 * Math.PI * i) / count + (rIdx % 2) * 0.06;
                double px = cx + radius * Math.cos(angle);
                double py = cy + radius * Math.sin(angle);

                if (nearAnyFinder(px, py, finderCenters, 33.0)) {
                    continue;
                }
                seed = seed * 2862933555777941757L + 3037000493L;
                int pick = (int) ((seed >>> 20) & 7L);
                if (pick <= 2) {
                    continue;
                }
                boolean useAccent = (pick == 7);
                g.setColor(useAccent ? palette.accent() : palette.primary());

                if (pick >= 5 && rIdx < ringRadii.length - 1) {
                    // 绘制沿径向延伸的圆润胶囊条
                    double px2 = cx + (radius + 11) * Math.cos(angle);
                    double py2 = cy + (radius + 11) * Math.sin(angle);
                    if (!nearAnyFinder(px2, py2, finderCenters, 33.0)) {
                        g.setStroke(new BasicStroke(7.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                        g.drawLine((int) Math.round(px), (int) Math.round(py),
                                (int) Math.round(px2), (int) Math.round(py2));
                        continue;
                    }
                }
                int dot = (rIdx == ringRadii.length - 1) ? 7 : 8;
                g.fillOval((int) Math.round(px - dot / 2.0), (int) Math.round(py - dot / 2.0), dot, dot);
            }
        }

        // 中心品牌徽章（柔和双圈底 + 小屋微插画）
        g.setColor(palette.softBg());
        g.fillOval(cx - 46, cy - 46, 92, 92);
        g.setColor(palette.accent());
        g.setStroke(new BasicStroke(2.4f));
        g.drawOval(cx - 42, cy - 42, 84, 84);

        drawCenterHouseLogo(g, cx, cy, palette);
        g.dispose();

        try (ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            ImageIO.write(img, "png", baos);
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(baos.toByteArray());
        } catch (IOException ex) {
            return "";
        }
    }

    private boolean nearAnyFinder(double x, double y, double[][] centers, double minDist) {
        for (double[] c : centers) {
            double dx = x - c[0];
            double dy = y - c[1];
            if (dx * dx + dy * dy < minDist * minDist) {
                return true;
            }
        }
        return false;
    }

    private void drawCircularFinder(Graphics2D g, double fx, double fy, ThemePalette palette) {
        int rOuter = 24;
        int rMid = 16;
        int rInner = 9;
        g.setColor(palette.primary());
        g.fillOval((int) Math.round(fx - rOuter), (int) Math.round(fy - rOuter), rOuter * 2, rOuter * 2);
        g.setColor(palette.softBg());
        g.fillOval((int) Math.round(fx - rMid), (int) Math.round(fy - rMid), rMid * 2, rMid * 2);
        g.setColor(palette.accent());
        g.fillOval((int) Math.round(fx - rInner), (int) Math.round(fy - rInner), rInner * 2, rInner * 2);
    }

    private void drawCenterHouseLogo(Graphics2D g, int cx, int cy, ThemePalette palette) {
        // 小屋主体微填充
        g.setColor(new Color(palette.accent().getRed(), palette.accent().getGreen(),
                palette.accent().getBlue(), 46));
        g.fill(new RoundRectangle2D.Double(cx - 17, cy - 4, 34, 24, 8, 8));

        // 屋顶三角折线
        g.setColor(palette.primary());
        g.setStroke(new BasicStroke(3.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        Path2D roof = new Path2D.Double();
        roof.moveTo(cx - 22, cy - 1);
        roof.lineTo(cx, cy - 19);
        roof.lineTo(cx + 22, cy - 1);
        g.draw(roof);

        // 墙体轮廓
        Path2D wall = new Path2D.Double();
        wall.moveTo(cx - 16, cy - 3);
        wall.lineTo(cx - 16, cy + 16);
        wall.quadTo(cx - 16, cy + 19, cx - 13, cy + 19);
        wall.lineTo(cx + 13, cy + 19);
        wall.quadTo(cx + 16, cy + 19, cx + 16, cy + 16);
        wall.lineTo(cx + 16, cy - 3);
        g.draw(wall);

        // 温暖小门窗
        g.setColor(palette.accent());
        g.fill(new RoundRectangle2D.Double(cx - 5.5, cy + 4, 11, 15, 5, 5));
    }

    private record ThemePalette(Color primary, Color accent, Color softBg) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record WxErrResponse(Integer errcode, String errmsg) {
    }

    public record WxacodeView(String base64Png, String locationName, String fullPath,
                              String theme, boolean placeholder) {
    }
}
