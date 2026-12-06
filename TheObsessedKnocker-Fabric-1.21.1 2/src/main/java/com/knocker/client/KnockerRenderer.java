package com.knocker.client;

import com.knocker.KnockerMod;
import com.knocker.entity.KnockerEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.resources.ResourceLocation;

/** El modelo del addon (geometry.knocker) es el esqueleto estandar de jugador: se reutiliza PlayerModel. */
public class KnockerRenderer extends HumanoidMobRenderer<KnockerEntity, PlayerModel<KnockerEntity>> {
    private static final String[] TEX = {"knocker", "knockerx", "knockert", "knockers", "knockerm"};

    public KnockerRenderer(EntityRendererProvider.Context ctx) {
        super(ctx, new PlayerModel<>(ctx.bakeLayer(ModelLayers.PLAYER), false), 0.5F);
    }

    @Override
    public ResourceLocation getTextureLocation(KnockerEntity e) {
        int v = Math.max(0, Math.min(TEX.length - 1, e.getVariant()));
        return KnockerMod.id("textures/entity/" + TEX[v] + ".png");
    }

    @Override
    protected void scale(KnockerEntity e, PoseStack ps, float partial) {
        ps.scale(0.9375F, 0.9375F, 0.9375F);
    }

    @Override
    public void render(KnockerEntity e, float yaw, float partial, PoseStack ps, MultiBufferSource buf, int light) {
        PlayerModel<KnockerEntity> m = getModel();
        m.crouching = e.isKnockerSneaking();
        boolean item = !e.getMainHandItem().isEmpty();
        m.rightArmPose = item ? HumanoidModel.ArmPose.ITEM : HumanoidModel.ArmPose.EMPTY;
        m.leftArmPose = HumanoidModel.ArmPose.EMPTY;
        super.render(e, yaw, partial, ps, buf, light);
    }

    @Override
    protected void setupRotations(KnockerEntity e, PoseStack ps, float bob, float yBodyRot, float partial, float scale) {
        super.setupRotations(e, ps, bob, yBodyRot, partial, scale);
        if (e.getLiePose() > 0) {
            ps.translate(0.0F, 0.1F, 0.0F);
            ps.mulPose(com.mojang.math.Axis.XP.rotationDegrees(-90.0F));
            ps.translate(0.0F, -0.9F, 0.0F);
        }
    }
}
