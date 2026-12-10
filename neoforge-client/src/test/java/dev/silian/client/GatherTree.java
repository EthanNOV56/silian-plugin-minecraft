package dev.silian.client;

import java.util.List;

/** Test-scope tree fixture record for offline PerceptionReplay diagnostics. */
record GatherTree(
        String blockId,
        List<GatherBlock> logs,
        List<GatherBlock> leaves,
        int trunkX,
        int trunkY,
        int trunkZ,
        int standX,
        int standY,
        int standZ,
        double distance) {
    GatherTree {
        logs = List.copyOf(logs);
        leaves = List.copyOf(leaves);
    }

    int totalLogs() {
        return logs.size();
    }

    int totalLeaves() {
        return leaves.size();
    }

    boolean sameTree(GatherTree other) {
        return other != null
                && trunkX == other.trunkX
                && trunkY == other.trunkY
                && trunkZ == other.trunkZ
                && blockId.equals(other.blockId);
    }

    @Override
    public String toString() {
        return "GatherTree[blockId=" + blockId
                + ", trunk=" + trunkX + "," + trunkY + "," + trunkZ
                + ", stand=" + standX + "," + standY + "," + standZ
                + ", logs=" + logs.size()
                + ", distance=" + distance + "]";
    }
}
