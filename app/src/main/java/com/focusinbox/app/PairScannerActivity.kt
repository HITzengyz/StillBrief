package com.focusinbox.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.CameraPreview
import com.journeyapps.barcodescanner.DefaultDecoderFactory
import org.json.JSONException
import kotlin.concurrent.thread

class PairScannerActivity : Activity() {
    private lateinit var camera:BarcodeView
    private lateinit var hint:TextView
    private lateinit var cancel:Button
    private var scanning=true
    private var resumed=false
    private var active=false

    override fun attachBaseContext(base:Context)=super.attachBaseContext(LocaleHelper.wrap(base))

    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val layout=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            gravity=Gravity.CENTER
            fitsSystemWindows=true
            setBackgroundColor(0xff101826.toInt())
        }
        val dp=resources.displayMetrics.density
        hint=TextView(this).apply {
            textSize=17f
            setTextColor(Color.WHITE)
            gravity=Gravity.CENTER
            setText(R.string.sync_aim)
            UiStyle.text(this,500)
        }
        layout.addView(hint,LinearLayout.LayoutParams(-1,0,1f))
        camera=BarcodeView(this).apply {
            isUseTextureView=true
            marginFraction=0.04
            decoderFactory=DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
            addStateListener(object:CameraPreview.StateListener {
                override fun previewSized() {}
                override fun previewStarted() {}
                override fun previewStopped() {}
                override fun cameraClosed() {}
                override fun cameraError(error:Exception) { if(scanning && active) done(R.string.sync_camera) }
            })
        }
        val size=resources.displayMetrics.run { minOf((widthPixels*0.89).toInt(),(heightPixels*0.60).toInt(),(420*dp).toInt()) }
        layout.addView(camera,size,size)
        cancel=Button(this).apply {
            setText(R.string.cancel)
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { finish() }
        }
        layout.addView(cancel,LinearLayout.LayoutParams(-1,0,1f))
        setContentView(layout)
        if(!permitted()) requestPermissions(arrayOf(Manifest.permission.CAMERA),1)
    }

    private fun permitted()=checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(code:Int,permissions:Array<out String>,results:IntArray) {
        super.onRequestPermissionsResult(code,permissions,results)
        if(code==1 && !permitted()) done(R.string.sync_camera)
        else startCamera()
    }
    override fun onResume() {
        super.onResume()
        resumed=true
        startCamera()
    }
    private fun startCamera() {
        if(!resumed || !scanning || active || isFinishing || !permitted()) return
        active=true
        camera.resume()
        camera.decodeContinuous { result ->
            if(!scanning || !active) return@decodeContinuous
            val invitation=try { PairInvitation(result.text) }
                catch(_:JSONException) { null } catch(_:IllegalArgumentException) { null }
            if(invitation==null) hint.setText(R.string.sync_invalid_qr)
            else confirm(invitation)
        }
    }
    override fun onPause() {
        resumed=false
        active=false
        camera.pause()
        super.onPause()
    }
    private fun confirm(invitation:PairInvitation) {
        scanning=false
        camera.pause()
        camera.visibility=View.INVISIBLE
        cancel.visibility=View.INVISIBLE
        hint.text=""
        confirmInvitation(invitation, { finish() }) {
            hint.setText(R.string.sync_connecting)
        }
    }
    private fun done(message:Int) {
        Toast.makeText(this,message,Toast.LENGTH_LONG).show()
        finish()
    }
}

internal fun Activity.confirmInvitation(invitation:PairInvitation,onClose:()->Unit,onStart:()->Unit) {
    val app=applicationContext
    MintDialogBuilder(this).setTitle(R.string.sync_cloud)
        .setMessage(getString(R.string.sync_share)+"\n\n"+invitation.origin)
        .setOnCancelListener { onClose() }
        .setNegativeButton(R.string.cancel) { _,_-> onClose() }
        .setPositiveButton(R.string.sync_enable) { _,_->
            onStart()
            thread(name="pair-device") {
                val message=try {
                    if(Settings(app).paired) R.string.sync_already_paired
                    else {
                        val profile=readCredential { invitation.claim() }
                        if(profile==null) R.string.sync_scan_failed
                        else when(readCredential { PlanSync.join(app,profile,invitation.origin) }) {
                            true -> R.string.sync_paired
                            false -> R.string.sync_already_paired
                            null -> R.string.task_file_error
                        }
                    }
                } catch(_:ExpiredInvitation) { R.string.sync_expired_qr }
                  catch(_:JSONException) { R.string.sync_scan_failed }
                runOnUiThread {
                    if(!isDestroyed && !isFinishing) {
                        Toast.makeText(this,message,Toast.LENGTH_LONG).show()
                        onClose()
                    }
                }
            }
        }.show()
}
