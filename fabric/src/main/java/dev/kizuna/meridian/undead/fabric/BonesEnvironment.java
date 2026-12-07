package dev.kizuna.meridian.undead.fabric;

import com.google.protobuf.InvalidProtocolBufferException;
import dev.kizuna.meridian.core.QiInventory;
import dev.kizuna.meridian.human.protocol.pb.EnvironmentHostMessages.DrawResult;
import dev.kizuna.meridian.human.protocol.pb.EnvironmentHostMessages.EnvironmentHostRequest;
import dev.kizuna.meridian.human.protocol.pb.EnvironmentHostMessages.EnvironmentHostResponse;
import dev.kizuna.meridian.human.protocol.pb.EnvironmentHostMessages.RegionDraw;
import dev.kizuna.meridian.human.protocol.pb.EnvironmentHostMessages.RegionQuery;
import dev.kizuna.meridian.human.protocol.pb.EnvironmentHostMessages.RegionRelease;
import dev.kizuna.meridian.protocol.BodyProtobuf;
import dev.kizuna.meridian.server.EnvironmentHostEntrypoint;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.loader.api.FabricLoader;

/**
 * 骨修和区域之间的真元往来：经 Human 环境宿主的字节入口取走（RegionDraw keep = true）、交回（RegionRelease）。
 * 取走的元不进 Human 的默认账户、也不放回，交回才回到区域；守恒口径是区域 + 默认账户 + 放回队列 + 魂火之和不变。
 * Human 是硬依赖，入口缺失、未绑定世界或答复失败都直接报错。
 */
final class BonesEnvironment {
    private static final String ENTRYPOINT = "meridian_environment_host";
    private static final int PROTOCOL_VERSION = 1;
    private static EnvironmentHostEntrypoint endpoint;

    private BonesEnvironment() { }

    /** 一笔取走的请求：ID、维度、方块坐标、想取的元数。重发时原样再发，Human 按 ID 去重。 */
    record Take(String id, String dimension, int blockX, int blockZ, double amount) {
        static Take fresh(String dimension, int blockX, int blockZ, double amount) {
            return new Take("meridian_undead:bones/" + UUID.randomUUID(), dimension, blockX, blockZ, amount);
        }
    }

    static DrawResult take(Take take) {
        // 同 ID 重发拿到首次结果；persisted 为真之前，调用方不把元记进魂火。
        EnvironmentHostResponse response = exchange(EnvironmentHostRequest.newBuilder()
                .setDraw(RegionDraw.newBuilder()
                        .setDrawId(take.id())
                        .setPosition(position(take.dimension(), take.blockX(), take.blockZ()))
                        .setAmount(take.amount())
                        .setKeep(true)));
        if (!response.hasDrawn()) {
            throw new IllegalStateException("环境宿主没有回取走结果：" + response.getResultCase());
        }
        return response.getDrawn();
    }

    /** 让 Human 忘掉一笔已记账的取走；删除写盘后才为真，没写盘就下一轮再发（幂等）。 */
    static boolean forget(String id) {
        EnvironmentHostResponse response = exchange(EnvironmentHostRequest.newBuilder().setForgetDraw(id));
        if (!response.hasForgottenDraw()) {
            throw new IllegalStateException("环境宿主没有回遗忘结果：" + response.getResultCase());
        }
        return response.getForgottenDraw().getPersisted();
    }

    static void release(String id, String dimension, int blockX, int blockZ, QiInventory qi) {
        // 交回同样按 ID 去重；Human 在区域下个窗口入账。
        if (qi.entries().isEmpty()) {
            return;
        }
        exchange(EnvironmentHostRequest.newBuilder()
                .setRelease(RegionRelease.newBuilder()
                        .setReleaseId(id)
                        .setPosition(position(dimension, blockX, blockZ))
                        .setReleasedQi(BodyProtobuf.toInventory(qi))));
    }

    /** 所在区域当前库存的总元数；没有区域的维度为空。 */
    static Optional<Double> regionQi(String dimension, int blockX, int blockZ) {
        EnvironmentHostResponse response = exchange(EnvironmentHostRequest.newBuilder()
                .setQuery(position(dimension, blockX, blockZ)));
        if (!response.hasRegion()) {
            return Optional.empty();
        }
        return Optional.of(BodyProtobuf.fromInventory(response.getRegion().getInventory()).totalQi());
    }

    private static RegionQuery position(String dimension, int blockX, int blockZ) {
        // 区域按方块坐标查，区块和维度的换算归 Human。
        return RegionQuery.newBuilder().setDimensionId(dimension).setBlockX(blockX).setBlockZ(blockZ).build();
    }

    private static EnvironmentHostResponse exchange(EnvironmentHostRequest.Builder operation) {
        // 每个请求新 ID，答复必须对得上；未绑定和失败答复都是宿主故障。
        EnvironmentHostRequest request = operation
                .setProtocolVersion(PROTOCOL_VERSION)
                .setRequestId(UUID.randomUUID().toString())
                .build();
        EnvironmentHostResponse response;
        try {
            response = EnvironmentHostResponse.parseFrom(endpoint().exchange(request.toByteArray()));
        } catch (InvalidProtocolBufferException invalid) {
            throw new IllegalStateException("环境宿主答复无法解析", invalid);
        }
        if (!response.getRequestId().equals(request.getRequestId())) {
            throw new IllegalStateException("环境宿主答复的请求 ID 不一致");
        }
        if (response.getUnbound()) {
            throw new IllegalStateException("环境宿主尚未绑定世界");
        }
        if (response.hasFailure()) {
            throw new IllegalStateException("环境宿主拒绝请求：" + response.getFailure().getCode());
        }
        return response;
    }

    private static EnvironmentHostEntrypoint endpoint() {
        // 第一次用时取入口；Human 是硬依赖，必须恰好一个。
        if (endpoint == null) {
            List<EnvironmentHostEntrypoint> entrypoints = FabricLoader.getInstance()
                    .getEntrypoints(ENTRYPOINT, EnvironmentHostEntrypoint.class);
            if (entrypoints.size() != 1) {
                throw new IllegalStateException("需要恰好一个 Human 环境宿主入口，实际 " + entrypoints.size());
            }
            endpoint = entrypoints.get(0);
        }
        return endpoint;
    }
}
