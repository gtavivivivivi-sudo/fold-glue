package com.darker.foldglue;

import android.content.Context;
import android.media.*;

/** Копия звука A: на самом A он продолжает играть (loopback + render). Нужен uid shell. */
class Sound {
    static final int RATE = 48000;
    private Object policy;
    AudioRecord record;

    Sound(Context context) throws Exception {
        String p = "android.media.audiopolicy.";
        Class<?> ruleClass = Class.forName(p + "AudioMixingRule"), ruleB = Class.forName(p + "AudioMixingRule$Builder");
        Object rules = ruleB.getConstructor().newInstance();
        ruleB.getMethod("setTargetMixRole", int.class).invoke(rules, ruleClass.getField("MIX_ROLE_PLAYERS").getInt(null));
        int byUsage = ruleClass.getField("RULE_MATCH_ATTRIBUTE_USAGE").getInt(null);
        for (int usage : new int[]{AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_UNKNOWN})
            ruleB.getMethod("addMixRule", int.class, Object.class)
                    .invoke(rules, byUsage, new AudioAttributes.Builder().setUsage(usage).build());
        Object rule = ruleB.getMethod("build").invoke(rules);

        Class<?> mixClass = Class.forName(p + "AudioMix"), mixB = Class.forName(p + "AudioMix$Builder");
        Object mixes = mixB.getConstructor(ruleClass).newInstance(rule);
        mixB.getMethod("setFormat", AudioFormat.class).invoke(mixes, new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build());
        mixB.getMethod("setRouteFlags", int.class).invoke(mixes, mixClass.getField("ROUTE_FLAG_LOOP_BACK_RENDER").getInt(null));
        Object mix = mixB.getMethod("build").invoke(mixes);

        Class<?> policyClass = Class.forName(p + "AudioPolicy"), policyB = Class.forName(p + "AudioPolicy$Builder");
        Object builder = policyB.getConstructor(Context.class).newInstance(context);
        policyB.getMethod("addMix", mixClass).invoke(builder, mix);
        policy = policyB.getMethod("build").invoke(builder);
        var register = AudioManager.class.getDeclaredMethod("registerAudioPolicyStatic", policyClass);
        register.setAccessible(true);
        int result = (int) register.invoke(null, policy);
        if (result != 0) throw new IllegalStateException("audio policy " + result);
        record = (AudioRecord) policyClass.getMethod("createAudioRecordSink", mixClass).invoke(policy, mix);
        record.startRecording();
    }

    void close() {
        try {
            record.release();
            var m = AudioManager.class.getDeclaredMethod("unregisterAudioPolicyAsyncStatic", policy.getClass());
            m.setAccessible(true);
            m.invoke(null, policy);
        } catch (Exception ignored) { }
    }
}
