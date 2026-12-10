package dev.silian.client;

import java.util.List;

/** Immutable result of one bounded nearby-drop scan for status views. */
record DropScan(List<DropsView.Item> items, boolean truncated) {
    DropScan {
        items = List.copyOf(items);
    }
}
