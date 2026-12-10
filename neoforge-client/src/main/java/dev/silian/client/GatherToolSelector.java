package dev.silian.client;

import java.util.Comparator;
import java.util.List;

/** Pure hotbar selection among vanilla-correct tools, with hand/empty-slot fallback. */
final class GatherToolSelector {
    static final int MIN_USABLE_DURABILITY = 6;

    private GatherToolSelector() {}

    static Selection select(List<GatherTool> tools, GatherTool handFallback, boolean requiresTool) {
        GatherTool lowDurability = null;
        for (GatherTool tool : tools) {
            if (tool.remaining() <= 5) {
                if (lowDurability == null || tool.remaining() > lowDurability.remaining()) {
                    lowDurability = tool;
                }
            }
        }
        GatherTool best = tools.stream()
                .filter(tool -> tool.remaining() >= MIN_USABLE_DURABILITY)
                .max(Comparator.comparingDouble(GatherTool::speed)
                        .thenComparingInt(GatherTool::remaining))
                .orElse(null);
        if (best != null) {
            return Selection.success(best);
        }
        if (lowDurability != null) {
            return Selection.failure("tool_exhausted");
        }
        if (handFallback != null) {
            return Selection.success(handFallback);
        }
        return Selection.failure(requiresTool ? "tool_required" : "no_empty_slot");
    }

    record Selection(GatherTool tool, String error) {
        static Selection success(GatherTool tool) {
            return new Selection(tool, null);
        }

        static Selection failure(String error) {
            return new Selection(null, error);
        }

        boolean success() {
            return error == null && tool != null;
        }
    }
}
