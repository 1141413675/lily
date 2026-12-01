package dev.lily.app.vision

import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/** 通话页的取景框；真正的相机开关与采样在 [Camera2StillCamera] 里。 */
@Composable
fun VisionCameraPreview(camera: Camera2StillCamera, front: Boolean, modifier: Modifier = Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            TextureView(context).also { view ->
                camera.bindPreview(view)
                camera.useLens(front)
            }
        },
        update = { camera.useLens(front) },
    )
    DisposableEffect(Unit) {
        onDispose { camera.clearPreview() }
    }
}
