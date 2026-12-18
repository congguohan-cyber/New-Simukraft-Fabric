package common.cn.nsimu.simukraft.fabric.mixin;

import java.util.Optional;
import net.minecraft.client.gui.screens.dialog.DialogScreen;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.server.dialog.DialogAction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(DialogScreen.class)
abstract class DialogScreenMixin {
    // Keep the cursor released while the server prepares the next page. Ordinary
    // close buttons, Escape, recruitment and other mods keep their own actions.
    @Inject(method = "runAction(Ljava/util/Optional;)V", at = @At("HEAD"), cancellable = true)
    private void simukraft$navigate(Optional<ClickEvent> event, CallbackInfo callback) {
        if (!(event.orElse(null) instanceof ClickEvent.RunCommand run)) return;
        String command = run.command();
        if (command.startsWith("/")) command = command.substring(1);
        if (!command.startsWith("simukraft ")) return;
        int start = "simukraft ".length();
        int end = command.indexOf(' ', start);
        if (end < 0) return;
        switch (command.substring(start, end)) {
            case "cityname", "territory", "upgrade", "district", "life", "works",
                    "office", "production", "bank", "warehouse" -> {
                ((DialogScreen<?>) (Object) this).runAction(event, DialogAction.NONE);
                callback.cancel();
            }
        }
    }
}
