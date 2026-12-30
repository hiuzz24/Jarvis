package dev.jarvis.shared.protocol;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.regex.Pattern;

/** Signed projection of a numeric adjustment, never a screen coordinate or a UIA invocation pattern. */
public record SliderTarget(boolean seconds, int index, BigDecimal value) {
    public static final String FIELD = "range_target";
    private static final Pattern FORM = Pattern.compile(
            "(seconds|range):([1-8])=(-?(?:0|[1-9][0-9]{0,9})(?:[.][0-9]{1,5})?)");

    public static SliderTarget parse(String input) {
        if (input==null || input.length()>48) return null;
        var match=FORM.matcher(input);
        if (!match.matches()) return null;
        boolean seconds="seconds".equals(match.group(1));
        var value=new BigDecimal(match.group(3));
        if (seconds && value.signum()<0) return null;
        return new SliderTarget(seconds,Integer.parseInt(match.group(2)),value);
    }

    public boolean matches(JsonNode row,String ref) {
        return ref!=null && ref.equals(row.path("ref").textValue()) && ToolCatalog.validSliderRange(row)
                && value.compareTo(row.path("min").decimalValue())>=0 && value.compareTo(row.path("max").decimalValue())<=0;
    }

    public boolean reached(double observed) {
        return Double.isFinite(observed) && value.subtract(BigDecimal.valueOf(observed)).abs()
                .compareTo(seconds ? BigDecimal.valueOf(2) : BigDecimal.ZERO)<=0;
    }
}
