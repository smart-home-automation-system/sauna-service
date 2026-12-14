package cloud.cholewa.sauna.lights;

import java.util.List;

/**
 * A colour of a light of the sauna (HAS-606) - the body of {@code POST /home/light/{id}/color} of light-service. Both
 * strips are plain RGB: the white channel is always sent 0, so nothing of an older scene mixes into a hue.
 *
 * @param rgb        red, green and blue, 0 to 255 each
 * @param white      the white channel - always 0
 * @param brightness 1 to 100 - the gain of an RGBW2 in the mode color
 */
public record LightColor(List<Integer> rgb, Integer white, Integer brightness) {

    public LightColor {
        rgb = List.copyOf(rgb);
    }

    static LightColor of(final int red, final int green, final int blue, final int brightness) {
        return new LightColor(List.of(red, green, blue), 0, brightness);
    }

    String rgbText() {
        return rgb.get(0) + "/" + rgb.get(1) + "/" + rgb.get(2);
    }
}
