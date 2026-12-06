package com.knocker.client;

import com.knocker.KnockerMod;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;

public class KnockerClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        EntityRendererRegistry.register(KnockerMod.KNOCKER, KnockerRenderer::new);
    }
}
