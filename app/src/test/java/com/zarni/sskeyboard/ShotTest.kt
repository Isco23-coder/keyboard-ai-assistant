package com.zarni.sskeyboard

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShotTest {
    @Test fun shot() {
        val out = System.getenv("SHOT") ?: return
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        Dicts.load(ctx)
        val svc = Robolectric.buildService(KeyboardService::class.java).create().get()
        svc.onCreateInputView()
        val edit = EditText(ctx); edit.setText("I said hel"); edit.setSelection(10)
        val cls = System.getenv("SHOT_CLS")?.toInt() ?: android.text.InputType.TYPE_CLASS_TEXT
        val ei = EditorInfo().apply { inputType = cls; imeOptions = EditorInfo.IME_ACTION_DONE }
        svc.testConnection = edit.onCreateInputConnection(EditorInfo()); svc.testEditorInfo = ei
        svc.onStartInputView(ei, false)
        val kb = svc.keyboardView
        kb.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        kb.layout(0, 0, 1080, kb.measuredHeight); kb.rebuild()
        val bm = Bitmap.createBitmap(1080, kb.measuredHeight, Bitmap.Config.ARGB_8888)
        kb.draw(Canvas(bm))
        File(out).outputStream().use { bm.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
