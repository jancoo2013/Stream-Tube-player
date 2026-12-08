// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab;

import org.mozilla.javascript.Context;
import org.mozilla.javascript.ContextFactory;
import org.mozilla.javascript.Function;
import org.mozilla.javascript.ScriptableObject;

/** NewPipe's player-script hook. Exposes only JavaScript primitives to the upstream function. */
final class PlayerScript {
    private PlayerScript() {}

    private static final class Timeout extends Error {}

    static String run(String code, String functionName, String... parameters) {
        long start = System.nanoTime();
        ContextFactory factory = new ContextFactory() {
            @Override protected Context makeContext() {
                Context context = super.makeContext();
                context.setInterpretedMode(true);
                context.setMaximumInterpreterStackDepth(256);
                context.setClassShutter(name -> false);
                context.setInstructionObserverThreshold(10000);
                return context;
            }
            @Override protected void observeInstructionCount(Context context, int instructions) {
                if (Thread.currentThread().isInterrupted() || System.nanoTime() - start > 5_000_000_000L)
                    throw new Timeout();
            }
        };
        try {
            return factory.call(context -> {
                ScriptableObject scope = context.initSafeStandardObjects();
                context.evaluateString(scope, code, functionName, 1, null);
                Function function = (Function) scope.get(functionName, scope);
                return Context.toString(function.call(context, scope, scope, parameters));
            });
        } catch (Timeout ignored) {
            throw new IllegalStateException("PLAYER_SCRIPT_BUDGET");
        }
    }
}
