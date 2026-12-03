package dev.j3fftw.litexpansion.machine;

import io.github.thebusybiscuit.slimefun4.libraries.dough.blocks.BlockPosition;
import org.bukkit.Location;
import org.bukkit.World;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MachineProgressPersistenceTest {

    private static World fakeWorld(String name) {
        UUID uid = UUID.nameUUIDFromBytes(name.getBytes());
        return (World) Proxy.newProxyInstance(
            World.class.getClassLoader(),
            new Class<?>[]{World.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getUID" -> uid;
                case "getName" -> name;
                case "equals" -> proxy == args[0];
                case "hashCode" -> uid.hashCode();
                case "toString" -> "FakeWorld(" + name + ")";
                default -> null;
            }
        );
    }

    private static MachineProgressStore newBackedStore(
        String key,
        int maxProgress,
        int idleValue,
        Map<String, String> backingStorage
    ) {
        return new MachineProgressStore(
            key,
            maxProgress,
            idleValue,
            (loc, k) -> backingStorage.get(storageId(loc, k)),
            (loc, k, v) -> {
                if (v == null) {
                    backingStorage.remove(storageId(loc, k));
                } else {
                    backingStorage.put(storageId(loc, k), v);
                }
            }
        );
    }

    private static String storageId(Location loc, String key) {
        return loc.getWorld().getName() + ":" + loc.getBlockX() + "," + loc.getBlockY() + "," + loc.getBlockZ() + ":" + key;
    }

    @Test
    void massFabricatorRestoresPersistedProgressAfterRestart() {
        World world = fakeWorld("world");
        Location loc = new Location(world, 12, 64, -8);
        BlockPosition pos = new BlockPosition(world, 12, 64, -8);
        Map<String, String> backing = new HashMap<>();
        MachineProgressStore store = newBackedStore("mass-fabricator-progress", 200, 0, backing);

        store.save(pos, loc, 137);
        assertEquals("137", backing.get(storageId(loc, "mass-fabricator-progress")));
        assertEquals(137, store.load(pos, loc));

        // Simulate server restart: in-memory map cleared, BlockStorage still holds "137"
        store.clearRuntimeCache();
        assertEquals(137, store.load(pos, loc));

        // Completing the cycle clears both cache and BlockStorage
        store.save(pos, loc, 0);
        assertNull(backing.get(storageId(loc, "mass-fabricator-progress")));
        assertEquals(0, store.load(pos, loc));
    }

    @Test
    void massFabricatorClampsInvalidAndOversizedStoredProgress() {
        MachineProgressStore store = newBackedStore("mass-fabricator-progress", 200, 0, new HashMap<>());
        assertEquals(0, store.parseStored(null));
        assertEquals(0, store.parseStored(""));
        assertEquals(0, store.parseStored("not-a-number"));
        assertEquals(0, store.parseStored("-5"));
        assertEquals(200, store.parseStored("9999"));
    }

    @Test
    void massFabricatorBreakRefundsConsumedScrapAndClearsStaleProgress() {
        World world = fakeWorld("world");
        Location loc = new Location(world, 4, 70, 9);
        BlockPosition pos = new BlockPosition(world, 4, 70, 9);
        Map<String, String> backing = new HashMap<>();
        MachineProgressStore store = newBackedStore("mass-fabricator-progress", 200, 0, backing);

        // Case 1: in-memory progress present on break
        store.save(pos, loc, 130);
        int refunded = store.clear(pos, loc);
        assertEquals(130, refunded);
        assertNull(backing.get(storageId(loc, "mass-fabricator-progress")));
        assertEquals(0, store.load(pos, loc));

        // Case 2: server restarted before break (in-memory empty, BlockStorage has persisted progress)
        backing.put(storageId(loc, "mass-fabricator-progress"), "75");
        int refundedFromStorage = store.clear(pos, loc);
        assertEquals(75, refundedFromStorage);
        assertNull(backing.get(storageId(loc, "mass-fabricator-progress")));
        assertEquals(0, store.load(pos, loc));
    }

    @Test
    void massFabricatorRefundSplitsIntoValidStacks() {
        assertEquals(List.of(64, 64, 2), MachineProgressStore.splitRefundStackSizes(130, 64));
        assertEquals(List.of(64, 64, 64, 8), MachineProgressStore.splitRefundStackSizes(200, 64));
        assertEquals(List.of(1, 1, 1), MachineProgressStore.splitRefundStackSizes(3, 0));
        assertTrue(MachineProgressStore.splitRefundStackSizes(0, 64).isEmpty());
        assertTrue(MachineProgressStore.splitRefundStackSizes(-1, 64).isEmpty());
    }

    @Test
    void recyclerRestoresPersistedProgressAndClearsOnBreak() {
        World world = fakeWorld("world");
        Location loc = new Location(world, -20, 65, 33);
        BlockPosition pos = new BlockPosition(world, -20, 65, 33);
        Map<String, String> backing = new HashMap<>();
        MachineProgressStore store = newBackedStore("recycler-progress", 10, -1, backing);

        // Idle when nothing persisted
        assertEquals(-1, store.load(pos, loc));
        assertEquals(-1, store.parseStored("corrupt"));
        assertEquals(-1, store.parseStored("-1"));

        // Tick 0 persisted (input already consumed; 0 > -1 must be saved)
        store.save(pos, loc, 0);
        assertEquals("0", backing.get(storageId(loc, "recycler-progress")));
        store.clearRuntimeCache();
        assertEquals(0, store.load(pos, loc));

        // Mid-cycle progress restored across restart
        store.save(pos, loc, 7);
        store.clearRuntimeCache();
        assertEquals(7, store.load(pos, loc));

        // Breaking clears stale progress in both cache and BlockStorage
        store.clear(pos, loc);
        assertNull(backing.get(storageId(loc, "recycler-progress")));
        assertEquals(-1, store.load(pos, loc));
    }
}
