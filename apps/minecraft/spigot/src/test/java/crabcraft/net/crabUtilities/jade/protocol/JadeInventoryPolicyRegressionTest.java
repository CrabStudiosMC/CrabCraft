package crabcraft.net.crabUtilities.jade.protocol;

import crabcraft.net.crabUtilities.jade.JadeBootstrap;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import crabcraft.net.crabUtilities.jade.protocol.provider.JadeProvider;
import crabcraft.net.crabUtilities.jade.protocol.provider.ServerDataProvider;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public final class JadeInventoryPolicyRegressionTest {

    private static final Set<String> INVENTORY_PROVIDER_IDS = Set.of(
            "minecraft:item_storage",
            "minecraft:furnace",
            "minecraft:shelf",
            "minecraft:lectern",
            "minecraft:jukebox",
            "minecraft:campfire");

    private JadeInventoryPolicyRegressionTest() {
    }

    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        JadeBootstrap.LOGGER = LoggerFactory.getLogger(JadeInventoryPolicyRegressionTest.class);
        JadeProtocol.init(false);

        Set<String> registered = registeredProviderIds();
        check(JadeProtocol.isActive(), "Jade did not become active after initialisation");
        check(registered.stream().noneMatch(INVENTORY_PROVIDER_IDS::contains),
                "inventory-bearing Jade providers were registered while disabled: " + registered);
        check(!registered.isEmpty(), "disabling inventory data disabled every Jade provider");
        verifyRegistryPolicy(Set.of("minecraft:pet_armor", "minecraft:potion_effects"));

        JadeProtocol.init(true);
        Set<String> inventoryEnabled = registeredProviderIds();
        check(inventoryEnabled.stream().anyMatch(INVENTORY_PROVIDER_IDS::contains),
                "inventory-bearing Jade providers were not registered when enabled");
        verifyRegistryPolicy(Set.of("minecraft:pet_armor", "minecraft:potion_effects",
                "minecraft:furnace", "minecraft:shelf", "minecraft:lectern", "minecraft:jukebox"));

        JadeProtocol.init(false);
        Set<String> reloaded = registeredProviderIds();
        check(reloaded.equals(registered),
                "reloading Jade retained stale or duplicate providers: " + reloaded);

        JadeProtocol.shutdown();
        check(!JadeProtocol.isActive(), "Jade remained active after shutdown");
    }

    private static void verifyRegistryPolicy(Set<String> nativeOnly) {
        int server = JadeProtocol.getServerProtocol();
        var nativeHandshake = JadeProtocol.createHandshake(server, List.of(Blocks.VINE));
        check(nativeHandshake.shearableBlocks().equals(List.of(Blocks.VINE)),
                "native Jade lost the server's shearable blocks");
        List<ServerDataProvider<?>> providers = new ArrayList<>();
        JadeProtocol.blockDataProviders.entries().forEach(entry -> providers.addAll(entry.getValue()));
        JadeProtocol.entityDataProviders.entries().forEach(entry -> providers.addAll(entry.getValue()));
        check(providers.stream().allMatch(provider -> provider.supportsProtocol(server)),
                "a native Jade provider was suppressed");
        for (int protocol : new int[] {776, 777, 778, 779, 780}) {
            if (protocol == server) continue;
            var translated = JadeProtocol.createHandshake(protocol, List.of(Blocks.VINE));
            check(translated.shearableBlocks().isEmpty(), "sent native block registry IDs to " + protocol);
            check(translated.blockProviderIds().equals(nativeHandshake.blockProviderIds())
                            && translated.entityProviderIds().equals(nativeHandshake.entityProviderIds()),
                    "provider indices no longer match the request codecs for " + protocol);
            var skipped = providers.stream().filter(provider -> !provider.supportsProtocol(protocol))
                    .map(provider -> provider.getUid().toString()).collect(Collectors.toSet());
            check(skipped.equals(nativeOnly), "wrong Jade registry policy for " + protocol + ": " + skipped);
        }
    }

    private static Set<String> registeredProviderIds() {
        return Stream.of(
                        JadeProtocol.blockDataProviders.entries(),
                        JadeProtocol.entityDataProviders.entries(),
                        JadeProtocol.itemStorageProviders.entries())
                .flatMap(stream -> stream)
                .flatMap(entry -> entry.getValue().stream())
                .map(JadeProvider::getUid)
                .map(Object::toString)
                .collect(Collectors.toSet());
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
