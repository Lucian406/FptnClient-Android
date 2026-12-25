/*
 * FPTN Android Client
 * Copyright (C) 2026  Skokov Stanislav, Enin Sergey
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 * Website: https://fptn.org
 */

package org.fptn.vpn.network.iprouting;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Full precedence order of the three IPv4 routing lists. The stored order always
 * contains all three lists; the UI filters it down to the currently enabled ones
 * and lets the user pick any permutation of those active lists.
 */
public final class IpRoutingPriority {
    public static final IpRoutingPriority DEFAULT = new IpRoutingPriority(
            List.of(IpRoutingStore.ListId.BLOCKED,
                    IpRoutingStore.ListId.VPN,
                    IpRoutingStore.ListId.DIRECT));

    private final List<IpRoutingStore.ListId> order;

    public IpRoutingPriority(List<IpRoutingStore.ListId> order) {
        if (order == null || order.size() != 3
                || !order.contains(IpRoutingStore.ListId.DIRECT)
                || !order.contains(IpRoutingStore.ListId.VPN)
                || !order.contains(IpRoutingStore.ListId.BLOCKED)) {
            throw new IllegalArgumentException("IpRoutingPriority must contain DIRECT, VPN and BLOCKED exactly once");
        }
        this.order = Collections.unmodifiableList(new ArrayList<>(order));
    }

    public List<IpRoutingStore.ListId> order() {
        return order;
    }

    /** Parses a comma- or '>'-separated full order; returns null for invalid input. */
    public static IpRoutingPriority fromString(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String[] parts = value.split("[,>]");
        List<IpRoutingStore.ListId> parsed = new ArrayList<>();
        for (String part : parts) {
            String name = part.trim().toUpperCase(Locale.ROOT);
            if (name.isEmpty()) {
                continue;
            }
            try {
                IpRoutingStore.ListId id = IpRoutingStore.ListId.valueOf(name);
                if (parsed.contains(id)) {
                    return null;
                }
                parsed.add(id);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
        if (parsed.size() != 3) {
            return null;
        }
        return new IpRoutingPriority(parsed);
    }

    public String toPreferenceString() {
        StringBuilder builder = new StringBuilder();
        for (IpRoutingStore.ListId id : order) {
            if (builder.length() > 0) {
                builder.append(',');
            }
            builder.append(id.name());
        }
        return builder.toString();
    }

    /** The stored order filtered to the lists that are currently enabled. */
    public List<IpRoutingStore.ListId> activeOrder(boolean directEnabled,
                                                   boolean vpnEnabled,
                                                   boolean blockedEnabled) {
        List<IpRoutingStore.ListId> active = new ArrayList<>();
        for (IpRoutingStore.ListId id : order) {
            boolean enabled = switch (id) {
                case DIRECT -> directEnabled;
                case VPN -> vpnEnabled;
                case BLOCKED -> blockedEnabled;
            };
            if (enabled) {
                active.add(id);
            }
        }
        return Collections.unmodifiableList(active);
    }

    /**
     * Applies a user-selected order of the active lists. Inactive lists keep their
     * previous relative order and are appended after the selected active order, so
     * re-enabling one later puts it at the lowest priority instead of losing the
     * user's choice.
     */
    public IpRoutingPriority withActiveOrder(List<IpRoutingStore.ListId> activeOrder) {
        List<IpRoutingStore.ListId> updated = new ArrayList<>();
        if (activeOrder != null) {
            for (IpRoutingStore.ListId id : activeOrder) {
                if (id != null && !updated.contains(id)) {
                    updated.add(id);
                }
            }
        }
        for (IpRoutingStore.ListId id : order) {
            if (!updated.contains(id)) {
                updated.add(id);
            }
        }
        return updated.size() == 3 ? new IpRoutingPriority(updated) : this;
    }

    /** All permutations of the given active lists (1 for 0/1 items, 2 for 2, 6 for 3). */
    public static List<List<IpRoutingStore.ListId>> permutations(List<IpRoutingStore.ListId> items) {
        if (items == null || items.isEmpty()) {
            return List.of(List.of());
        }
        List<List<IpRoutingStore.ListId>> result = new ArrayList<>();
        permute(new ArrayList<>(items), 0, result);
        return result;
    }

    private static void permute(List<IpRoutingStore.ListId> items, int index,
                                List<List<IpRoutingStore.ListId>> result) {
        if (index == items.size()) {
            result.add(Collections.unmodifiableList(new ArrayList<>(items)));
            return;
        }
        for (int i = index; i < items.size(); i++) {
            Collections.swap(items, index, i);
            permute(items, index + 1, result);
            Collections.swap(items, index, i);
        }
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof IpRoutingPriority
                && order.equals(((IpRoutingPriority) other).order);
    }

    @Override
    public int hashCode() {
        return order.hashCode();
    }

    @Override
    public String toString() {
        return toPreferenceString();
    }
}
