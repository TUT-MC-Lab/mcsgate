package com.mcsgate.client;

import com.mcsgate.auth.PasswordHash;
import com.mcsgate.net.LoginRequestPayload;
import com.mcsgate.net.LoginResponsePayload;
import com.mcsgate.net.LoginResultPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

import java.util.Base64;
import java.util.concurrent.CompletableFuture;

/**
 * 进服前登录界面：只要求输入密码。
 *
 * <p>账号名由服务端在连接握手时看到并随 LoginRequestPayload 下发，只读显示。
 * 界面没有“跳过”按钮；取消会通知服务端拒绝本次连接，未认证时客户端不会进入世界。</p>
 */
public final class McsgateLoginScreen extends Screen {
    private final LoginRequestPayload request;
    private EditBox passwordEdit;
    private Button loginButton;
    private Button cancelButton;
    private boolean waiting;
    private boolean success;
    private boolean cancelRequested;
    private int proofRequestId;
    private String message = "请输入密码完成 MCSGate 登录。";
    private int formLeft;
    private int fieldY;

    public McsgateLoginScreen(LoginRequestPayload request) {
        super(Component.literal("MCSGate 登录"));
        this.request = request;
    }

    @Override
    protected void init() {
        int editWidth = Math.min(220, this.width - 40);
        this.formLeft = this.width / 2 - editWidth / 2;
        this.fieldY = this.height / 2 - 10;

        this.passwordEdit = new EditBox(this.font, this.formLeft, this.fieldY, editWidth, 20, Component.literal("密码"));
        this.passwordEdit.setMaxLength(64);
        this.passwordEdit.setHint(Component.literal("请输入密码"));
        this.passwordEdit.setFormatter((value, cursor) ->
                FormattedCharSequence.forward("*".repeat(value.length()), Style.EMPTY));
        this.passwordEdit.setResponder(value -> updateControls());
        this.addWidget(this.passwordEdit);

        int buttonY = this.fieldY + 58;
        int gap = 8;
        int buttonWidth = (editWidth - gap) / 2;
        this.loginButton = this.addRenderableWidget(Button.builder(
                        Component.literal("登录"), button -> submit())
                .bounds(this.formLeft, buttonY, buttonWidth, 20).build());
        this.cancelButton = this.addRenderableWidget(Button.builder(
                        Component.literal("取消"), button -> cancel())
                .bounds(this.formLeft + buttonWidth + gap, buttonY, editWidth - buttonWidth - gap, 20).build());
        updateControls();
    }

    @Override
    protected void setInitialFocus() {
        if (this.passwordEdit != null) {
            this.setInitialFocus(this.passwordEdit);
        }
    }

    private void updateControls() {
        boolean canEdit = !waiting && !success && !cancelRequested;
        this.passwordEdit.setEditable(canEdit);
        if (this.loginButton != null) {
            this.loginButton.active = canEdit && !this.passwordEdit.getValue().isEmpty();
        }
        if (this.cancelButton != null) {
            this.cancelButton.active = !success && !cancelRequested;
        }
    }

    private void submit() {
        if (waiting || success || cancelRequested) return;
        String password = this.passwordEdit.getValue();
        if (password.isEmpty()) {
            message = "请输入密码。";
            return;
        }

        byte[] salt;
        byte[] nonce;
        try {
            salt = Base64.getDecoder().decode(request.salt());
            nonce = Base64.getDecoder().decode(request.nonce());
        } catch (IllegalArgumentException e) {
            message = "登录参数异常，请重新连接。";
            return;
        }

        this.passwordEdit.setValue("");
        waiting = true;
        message = "正在验证……";
        updateControls();
        final int requestId = ++proofRequestId;
        final String typedPassword = password;
        // PBKDF2 放到后台线程，避免 210k 次迭代阻塞客户端渲染线程，也让验证中仍能响应取消。
        CompletableFuture.supplyAsync(() ->
                        PasswordHash.proof(typedPassword, request.iterations(), salt, nonce, request.username()))
                .whenComplete((proof, error) -> {
                    Minecraft minecraft = Minecraft.getInstance();
                    if (minecraft == null) return;
                    minecraft.execute(() -> {
                        if (requestId != proofRequestId || cancelRequested || success || !waiting) return;
                        if (error != null) {
                            waiting = false;
                            message = "无法计算登录证明，请重试。";
                            updateControls();
                            this.passwordEdit.setEditable(true);
                            this.setFocused(this.passwordEdit);
                            return;
                        }
                        ClientLoginBridge.send(new LoginResponsePayload(false, proof));
                    });
                });
    }

    private void cancel() {
        if (success || cancelRequested) return;
        cancelRequested = true;
        waiting = false;
        proofRequestId++;
        message = "正在取消登录……";
        updateControls();
        ClientLoginBridge.cancel();
    }

    void onResult(LoginResultPayload result) {
        if (cancelRequested) return;
        waiting = false;
        if (result.success()) {
            success = true;
            message = result.message();
        } else {
            message = result.message();
            this.passwordEdit.setValue("");
            this.passwordEdit.setEditable(true);
            this.setFocused(this.passwordEdit);
        }
        updateControls();
    }

    @Override
    public void onClose() {
        cancel();
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if ((keyCode == 257 || keyCode == 335) && !waiting && !success && !cancelRequested) {
            submit();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        int center = this.width / 2;
        graphics.drawCenteredString(this.font, this.title, center, this.fieldY - 70, 0xFFFFFF);
        graphics.drawCenteredString(this.font,
                Component.literal("账号：" + request.username()), center, this.fieldY - 42, 0xA0A0A0);
        graphics.drawString(this.font, Component.literal("密码"), this.formLeft, this.fieldY - 12, 0xA0A0A0);
        this.passwordEdit.render(graphics, mouseX, mouseY, partialTick);
        int color = success ? 0x55FF55 : (message.startsWith("正在") ? 0xA0A0A0 : 0xFF5555);
        graphics.drawCenteredString(this.font, Component.literal(message), center, this.fieldY + 26, color);
    }
}
