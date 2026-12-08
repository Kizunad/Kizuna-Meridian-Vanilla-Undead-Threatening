package dev.kizuna.meridian.undead.fabric;

import dev.kizuna.meridian.protocol.HealthHostProtobuf;
import dev.kizuna.meridian.protocol.pb.BodyMessages.BodySnapshot;
import dev.kizuna.meridian.protocol.pb.HealthHostMessages.HealthHostResponse;
import dev.kizuna.meridian.protocol.pb.MeridianMessages.FailureCode;
import dev.kizuna.meridian.protocol.pb.MeridianMessages.RequestFailure;
import dev.kizuna.meridian.server.BodyHealthHost;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/** 测试用第二家健康宿主：只对登记过的身份交出同一具身体，造出两家认领。 */
public final class LeapConflictHost implements BodyHealthHost {
    private static final Map<String, BodySnapshot> CLAIMED = new HashMap<>();
    private static final Map<String, Integer> READS = new HashMap<>();

    static void claim(String subjectId, BodySnapshot body) {
        CLAIMED.put(subjectId, body);
        READS.put(subjectId, 0);
    }

    /** 撤回认领，返回这期间被读身体的次数。 */
    static int release(String subjectId) {
        CLAIMED.remove(subjectId);
        Integer reads = READS.remove(subjectId);
        return reads == null ? 0 : reads;
    }

    @Override
    public Optional<BodySnapshot> inspect(String subjectId) {
        // 只认登记过的身份；其余一律未绑定，不打扰别的用例。
        BodySnapshot body = CLAIMED.get(subjectId);
        if (body != null) {
            READS.merge(subjectId, 1, Integer::sum);
        }
        return Optional.ofNullable(body);
    }

    @Override
    public byte[] exchange(byte[] payload) {
        // 认领的身份不接受改写；没认领的明确回未绑定，让调用方去找别家。
        var request = HealthHostProtobuf.decodeRequest(payload);
        var response = HealthHostResponse.newBuilder().setProtocolVersion(1).setRequestId(request.getRequestId());
        if (CLAIMED.containsKey(request.getSubjectId())) {
            response.setFailure(RequestFailure.newBuilder().setCode(FailureCode.INTERNAL_ERROR));
        } else {
            response.setUnbound(true);
        }
        return HealthHostProtobuf.encodeResponse(response.build());
    }
}
