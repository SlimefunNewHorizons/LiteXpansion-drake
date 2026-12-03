package dev.j3fftw.litexpansion.machine;

import io.github.thebusybiscuit.slimefun4.libraries.dough.blocks.BlockPosition;
import me.mrCookieSlime.Slimefun.api.BlockStorage;
import org.bukkit.Location;
import org.bukkit.inventory.ItemStack;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe, BlockStorage-backed progress store for machines that consume inputs before
 * completing their cycle and do not use Slimefun's MachineProcessor.
 */
final class MachineProgressStore {

    @FunctionalInterface
    interface PersistenceWriter {
        void write(@Nonnull Location location, @Nonnull String key, @Nullable String value);
    }

    @FunctionalInterface
    interface PersistenceReader {
        @Nullable
        String read(@Nonnull Location location, @Nonnull String key);
    }

    private final String storageKey;
    private final int maxProgress;
    private final int idleValue;
    private final PersistenceReader reader;
    private final PersistenceWriter writer;
    private final Map<BlockPosition, Integer> cache = new ConcurrentHashMap<>();

    MachineProgressStore(@Nonnull String storageKey, int maxProgress, int idleValue) {
        this(storageKey, maxProgress, idleValue, BlockStorage::getLocationInfo, BlockStorage::addBlockInfo);
    }

    MachineProgressStore(
        @Nonnull String storageKey,
        int maxProgress,
        int idleValue,
        @Nonnull PersistenceReader reader,
        @Nonnull PersistenceWriter writer
    ) {
        this.storageKey = storageKey;
        this.maxProgress = maxProgress;
        this.idleValue = idleValue;
        this.reader = reader;
        this.writer = writer;
    }

    int parseStored(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return idleValue;
        }
        try {
            int parsed = Integer.parseInt(raw.trim());
            if (parsed <= idleValue) {
                return idleValue;
            }
            return Math.min(parsed, maxProgress);
        } catch (NumberFormatException ignored) {
            return idleValue;
        }
    }

    int load(@Nonnull BlockPosition pos, @Nullable Location location) {
        Integer cached = cache.get(pos);
        if (cached != null) {
            return Math.max(idleValue, Math.min(cached, maxProgress));
        }
        String raw = location != null ? reader.read(location, storageKey) : null;
        int parsed = parseStored(raw);
        if (parsed > idleValue) {
            cache.put(pos, parsed);
        }
        return parsed;
    }

    void save(@Nonnull BlockPosition pos, @Nullable Location location, int value) {
        if (value <= idleValue) {
            cache.remove(pos);
            if (location != null) {
                writer.write(location, storageKey, null);
            }
        } else {
            int clamped = Math.min(value, maxProgress);
            cache.put(pos, clamped);
            if (location != null) {
                writer.write(location, storageKey, String.valueOf(clamped));
            }
        }
    }

    int clear(@Nonnull BlockPosition pos, @Nullable Location location) {
        Integer inMemory = cache.remove(pos);
        int effective;
        if (inMemory != null) {
            effective = Math.max(idleValue, Math.min(inMemory, maxProgress));
        } else {
            String raw = location != null ? reader.read(location, storageKey) : null;
            effective = parseStored(raw);
        }
        if (location != null) {
            writer.write(location, storageKey, null);
        }
        return effective;
    }

    void clearRuntimeCache() {
        cache.clear();
    }

    @Nonnull
    static List<Integer> splitRefundStackSizes(int consumedAmount, int maxStackSize) {
        List<Integer> sizes = new ArrayList<>();
        if (consumedAmount <= 0) {
            return sizes;
        }
        int safeMax = Math.max(1, maxStackSize);
        int remaining = consumedAmount;
        while (remaining > 0) {
            int stackSize = Math.min(remaining, safeMax);
            sizes.add(stackSize);
            remaining -= stackSize;
        }
        return sizes;
    }

    @Nonnull
    static List<ItemStack> buildRefundDrops(int consumedAmount, @Nonnull ItemStack template) {
        List<ItemStack> refund = new ArrayList<>();
        for (int stackSize : splitRefundStackSizes(consumedAmount, template.getMaxStackSize())) {
            ItemStack drop = template.clone();
            drop.setAmount(stackSize);
            refund.add(drop);
        }
        return refund;
    }
}
