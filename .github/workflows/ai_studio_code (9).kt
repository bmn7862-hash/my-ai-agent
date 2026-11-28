package com.myagent.phoneai

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import java.util.concurrent.Executors

class AgentAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: AgentAccessibilityService? = null
    }

    data class UiItem(
        val index: Int,
        val label: String,
        val bounds: Rect,
        val clickable: Boolean,
        val editable: Boolean,
        val node: AccessibilityNodeInfo
    )

    @Volatile
    private var isRunning = false
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    var onLog: ((String) -> Unit)? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Events handled on demand during task loop
    }

    override fun onInterrupt() {
        isRunning = false
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        instance = null
    }

    fun stopTask() {
        isRunning = false
        log("কাজ থামানো হয়েছে।")
    }

    fun startTask(apiKey: String, modelName: String, goal: String) {
        if (isRunning) {
            log("আগের একটি কাজ চলছে, দয়া করে অপেক্ষা করুন বা থামান।")
            return
        }
        isRunning = true
        executor.execute {
            val history = mutableListOf<String>()
            val installedApps = getInstalledAppNames()
            log("নতুন কাজ শুরু: $goal")

            try {
                for (step in 1..15) {
                    if (!isRunning) break

                    val uiItems = mutableListOf<UiItem>()
                    var currentPkg = "unknown"

                    // Read UI tree safely on main thread
                    val latch = java.util.concurrent.CountDownLatch(1)
                    mainHandler.post {
                        val root = rootInActiveWindow
                        if (root != null) {
                            currentPkg = root.packageName?.toString() ?: "unknown"
                            collectNodes(root, uiItems)
                        }
                        latch.countDown()
                    }
                    latch.await()

                    val screenSummary = if (uiItems.isEmpty()) {
                        "(স্ক্রিনে কোনো ইন্টারঅ্যাক্টিভ এলিমেন্ট পাওয়া যায়নি)"
                    } else {
                        uiItems.joinToString("\n") { "[${it.index}] ${it.label}" }
                    }

                    log("ধাপ $step: AI চিন্তা করছে...")
                    val decision = GeminiClient.decideNextAction(
                        apiKey = apiKey,
                        modelName = modelName,
                        userGoal = goal,
                        installedApps = installedApps,
                        currentPackage = currentPkg,
                        screenElements = screenSummary,
                        history = history
                    )

                    if (!isRunning) break

                    val action = decision.optString("action", "done")
                    val thought = decision.optString("thought", "")
                    log("AI ($action): $thought")
                    history.add("$action($thought)")

                    when (action) {
                        "open_app" -> {
                            val appName = decision.optString("app_name", "")
                            val opened = openAppByName(appName)
                            if (!opened) log("অ্যাপ খুঁজে পাওয়া যায়নি: $appName")
                        }
                        "click" -> {
                            val idx = decision.optInt("index", -1)
                            val item = uiItems.firstOrNull { it.index == idx }
                            if (item != null) {
                                clickItem(item)
                            } else {
                                log("ভুল ইনডেক্স ক্লিক: $idx")
                            }
                        }
                        "type" -> {
                            val idx = decision.optInt("index", -1)
                            val text = decision.optString("text", "")
                            val item = uiItems.firstOrNull { it.index == idx }
                            if (item != null) {
                                typeText(item, text)
                            } else {
                                log("ভুল ইনডেক্স টাইপ: $idx")
                            }
                        }
                        "scroll" -> {
                            val dir = decision.optString("direction", "down")
                            swipeScroll(dir)
                        }
                        "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
                        "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
                        "wait" -> Thread.sleep(1500)
                        "done" -> {
                            val msg = decision.optString("message", "কাজ সম্পন্ন হয়েছে।")
                            log("সমাপ্ত: $msg")
                            showToast(msg)
                            break
                        }
                        else -> {
                            log("অজানা অ্যাকশন: $action")
                            break
                        }
                    }

                    Thread.sleep(1800)
                }
            } catch (e: Exception) {
                log("ত্রুটি: ${e.message}")
            } finally {
                isRunning = false
            }
        }
    }

    private fun collectNodes(node: AccessibilityNodeInfo?, list: MutableList<UiItem>) {
        if (node == null || list.size >= 60) return
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val isClick = node.isClickable
        val isEdit = node.isEditable

        if (text.isNotEmpty() || desc.isNotEmpty() || isClick || isEdit) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.width() > 0 && rect.height() > 0) {
                val typeTag = when {
                    isEdit -> "Input"
                    isClick -> "Btn"
                    else -> "Text"
                }
                val combined = listOf(text, desc).filter { it.isNotEmpty() }.joinToString(" | ")
                val label = "($typeTag) ${combined.ifEmpty { "NoText" }}"
                list.add(UiItem(list.size, label, rect, isClick, isEdit, node))
            }
        }

        for (i in 0 until node.childCount) {
            collectNodes(node.getChild(i), list)
        }
    }

    private fun clickItem(item: UiItem) {
        val latch = java.util.concurrent.CountDownLatch(1)
        mainHandler.post {
            var clicked = item.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            if (!clicked) {
                var parent = item.node.parent
                while (parent != null && !clicked) {
                    if (parent.isClickable) {
                        clicked = parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    }
                    parent = parent.parent
                }
            }
            if (!clicked) {
                tapCoordinates(item.bounds.centerX().toFloat(), item.bounds.centerY().toFloat())
            }
            latch.countDown()
        }
        latch.await()
    }

    private fun typeText(item: UiItem, text: String) {
        val latch = java.util.concurrent.CountDownLatch(1)
        mainHandler.post {
            item.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            item.node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            val success = item.node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            if (!success) {
                val focused = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                focused?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            }
            latch.countDown()
        }
        latch.await()
    }

    private fun tapCoordinates(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 100))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun swipeScroll(direction: String) {
        val dm = resources.displayMetrics
        val x = dm.widthPixels / 2f
        val startY = if (direction == "up") dm.heightPixels * 0.3f else dm.heightPixels * 0.75f
        val endY = if (direction == "up") dm.heightPixels * 0.75f else dm.heightPixels * 0.3f
        val path = Path().apply {
            moveTo(x, startY)
            lineTo(x, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 400))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun getInstalledAppNames(): String {
        val pm = packageManager
        val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
        return apps.mapNotNull { info ->
            if (pm.getLaunchIntentForPackage(info.packageName) != null) {
                info.loadLabel(pm).toString()
            } else null
        }.distinct().sorted().take(80).joinToString(", ")
    }

    private fun openAppByName(targetName: String): Boolean {
        val pm = packageManager
        val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
        val launchable = apps.filter { pm.getLaunchIntentForPackage(it.packageName) != null }

        val match = launchable.firstOrNull {
            it.loadLabel(pm).toString().equals(targetName, ignoreCase = true)
        } ?: launchable.firstOrNull {
            it.loadLabel(pm).toString().contains(targetName, ignoreCase = true)
        }

        return if (match != null) {
            val intent = pm.getLaunchIntentForPackage(match.packageName)
            intent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            true
        } else {
            false
        }
    }

    private fun log(message: String) {
        mainHandler.post { onLog?.invoke(message) }
    }

    private fun showToast(msg: String) {
        mainHandler.post { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
    }
}