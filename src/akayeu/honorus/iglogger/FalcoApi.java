package akayeu.honorus.iglogger;

import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class FalcoApi<T> {
    static final String OWNER = "com.facebook.falco.fabric.FFSingletonJNILogger";
    static final String NETWORK = "setNetworkAvailable";
    private static final int REQUIRED = Modifier.PUBLIC | Modifier.STATIC | Modifier.NATIVE;
    private static final String STRING = "Ljava/lang/String;";
    private static final String CONFIG = "(" + STRING + ")V";
    private static final String SINGLE = "(J" + STRING + "JZJZJJ" + STRING + STRING + ")V";
    private static final String DECISION = "(J" + STRING + "JZJJ" + STRING
            + "Lcom/facebook/falco/fabric/FFSingletonJNILogger$CollectionControlDecision;" + STRING + ")V";
    private static final String BATCH = "([JI[" + STRING + "[J[J[J[" + STRING + "[" + STRING + "[I";
    private static final String QUEUED = "(J" + STRING + "JJJ" + STRING + STRING + "IZZ)V";

    private final List<T> events = new ArrayList<>();
    private boolean hasAppId;
    private boolean hasBasePath;
    private boolean hasLog;
    private boolean incompatible;
    private T network;
    private boolean networkIncompatible;

    static FalcoApi<Method> resolve(ClassLoader loader) throws ClassNotFoundException {
        Class<?> owner = Class.forName(OWNER, false, loader);
        FalcoApi<Method> api = new FalcoApi<>();
        for (Method method : owner.getDeclaredMethods()) {
            if (!isRelevant(method.getName())) {
                continue;
            }
            String descriptor = MethodType.methodType(method.getReturnType(),
                    method.getParameterTypes()).toMethodDescriptorString();
            api.inspect(method, method.getName(), descriptor, method.getModifiers());
        }
        return api;
    }

    static boolean isEvent(String name) {
        return name.startsWith("log") || name.startsWith("nativeEnqueueEvent");
    }

    private static boolean isRelevant(String name) {
        return isEvent(name) || name.equals("setAppId") || name.equals("setBaseFilePath")
                || NETWORK.equals(name);
    }

    void inspect(T method, String name, String descriptor, int flags) {
        if (!isRelevant(name)) {
            return;
        }
        boolean supported = (flags & REQUIRED) == REQUIRED && !Modifier.isSynchronized(flags);
        if (NETWORK.equals(name)) {
            if (network != null || !supported || !"(Z)V".equals(descriptor)) {
                networkIncompatible = true;
            } else {
                network = method;
            }
            return;
        }
        if (!supported) {
            incompatible = true;
            return;
        }
        String expected;
        switch (name) {
            case "setAppId":
                hasAppId = CONFIG.equals(descriptor);
                incompatible |= !hasAppId;
                return;
            case "setBaseFilePath":
                hasBasePath = CONFIG.equals(descriptor);
                incompatible |= !hasBasePath;
                return;
            case "log":
                hasLog = true;
                expected = SINGLE;
                break;
            case "logWithPlatformSampling":
                expected = SINGLE;
                break;
            case "logWithCollectionControlDecision":
                expected = DECISION;
                break;
            case "logBatched":
                expected = BATCH + ")V";
                break;
            case "logBatchedMixed":
                expected = BATCH + "[Z)V";
                break;
            case "logBatchedCompressed":
                expected = "(ILjava/nio/ByteBuffer;I)V";
                break;
            case "nativeEnqueueEvent":
                expected = QUEUED;
                break;
            default:
                incompatible = true;
                return;
        }
        if (expected.equals(descriptor)) {
            events.add(method);
        } else {
            incompatible = true;
        }
    }

    List<T> targets() {
        if (incompatible || !hasAppId || !hasBasePath || !hasLog) {
            return Collections.emptyList();
        }
        return Collections.unmodifiableList(events);
    }

    T networkTarget() {
        return networkIncompatible || targets().isEmpty() ? null : network;
    }
}
