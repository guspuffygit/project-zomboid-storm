package io.pzstorm.storm.advice.client.modelmeshwait;

import io.pzstorm.storm.logging.StormLogger;
import java.lang.reflect.Field;
import java.util.List;
import zombie.GameWindow;
import zombie.asset.AssetPath;
import zombie.core.skinnedmodel.model.MeshAssetManager;
import zombie.core.skinnedmodel.model.ModelMesh;
import zombie.fileSystem.FileTask;
import zombie.scripting.ScriptManager;
import zombie.scripting.objects.AnimationsMesh;

/**
 * Queues the animation meshes ahead of the texture loads that are already waiting.
 *
 * <p>{@code ModelManager.initAnimationMeshes} blocks the game thread until every animation mesh is
 * loaded. Mesh tasks run at file priority 6 and texture tasks at 7, so the meshes wait behind every
 * queued texture, and the texture workers are themselves throttled by the render thread's upload
 * rate. Starting the mesh loads here and raising their priority lets them run first. Vanilla then
 * finds each mesh in the asset table and skips its own load call.
 *
 * <p>Fail-soft: any error disables this permanently and vanilla loads the meshes itself.
 */
public final class AnimationMeshLoadFirst {

    public static final int PRIORITY = 8;

    public static volatile boolean disabled;

    private AnimationMeshLoadFirst() {}

    public static void queue() {
        if (disabled) {
            return;
        }
        try {
            int started = 0;
            for (AnimationsMesh am : ScriptManager.instance.getAllAnimationsMeshes()) {
                if (MeshAssetManager.instance.getAssetTable().get(am.meshFile) != null) {
                    continue;
                }
                ModelMesh.MeshAssetParams params = new ModelMesh.MeshAssetParams();
                params.isStatic = false;
                params.animationsMesh = null;
                params.postProcess = am.postProcess;
                MeshAssetManager.instance.load(new AssetPath(am.meshFile), params);
                started++;
            }
            if (started == 0) {
                return;
            }
            int raised = raiseQueuedMeshTasks();
            StormLogger.LOGGER.info(
                    "Queued {} animation mesh load(s) ahead of textures ({} task(s) raised)",
                    started,
                    raised);
        } catch (Throwable t) {
            disabled = true;
            StormLogger.LOGGER.error("AnimationMeshLoadFirst disabled after error", t);
        }
    }

    /** New tasks sit in the file system's {@code added} list until the next pump sorts them. */
    private static int raiseQueuedMeshTasks() throws ReflectiveOperationException {
        Object fileSystem = GameWindow.fileSystem;
        Field addedField = fileSystem.getClass().getDeclaredField("added");
        addedField.setAccessible(true);
        List<?> added = (List<?>) addedField.get(fileSystem);
        Field taskField = null;
        int raised = 0;
        for (int i = 0; i < added.size(); i++) {
            Object item = added.get(i);
            if (taskField == null) {
                taskField = item.getClass().getDeclaredField("task");
                taskField.setAccessible(true);
            }
            Object task = taskField.get(item);
            if (task instanceof FileTask
                    && task.getClass().getSimpleName().equals("FileTask_LoadMesh")) {
                ((FileTask) task).setPriority(PRIORITY);
                raised++;
            }
        }
        return raised;
    }
}
