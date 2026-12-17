package com.neondrive.car.ui

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.neondrive.car.NeonDriveApp
import com.neondrive.car.R
import com.neondrive.car.overlay.CarDockOverlayService
import com.neondrive.car.theme.ThemeManager
import java.util.concurrent.Executors

object AppsDrawerDialog {

    private data class AppEntry(
        val label: String,
        val packageName: String,
        val icon: Drawable
    )

    private val loaderExecutor = Executors.newSingleThreadExecutor()

    fun show(context: Context) {
        val palette = ThemeManager.resolve(NeonDriveApp.instance.prefs.themeId)

        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_apps, null)
        dialog.setContentView(view)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = view.findViewById<LinearLayout>(R.id.dialogAppsRoot)
        root.background = ThemeManager.makeCardDrawable(context, palette, cornerDp = 22f)

        val title = view.findViewById<TextView>(R.id.tvAppsDialogTitle)
        title.setTextColor(palette.textPrimary)

        val rv = view.findViewById<RecyclerView>(R.id.rvApps)
        rv.layoutManager = GridLayoutManager(context, 4)

        val adapter = AppsAdapter(palette.textPrimary) { entry ->
            CarDockOverlayService.startIfPermitted(context)
            val launch = context.packageManager.getLaunchIntentForPackage(entry.packageName)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
            }
            dialog.dismiss()
        }
        rv.adapter = adapter

        dialog.show()
        val width = (context.resources.displayMetrics.widthPixels * 0.76f).toInt()
        dialog.window?.setLayout(width, LinearLayout.LayoutParams.WRAP_CONTENT)

        val mainHandler = Handler(Looper.getMainLooper())
        loaderExecutor.execute {
            val pm = context.packageManager
            val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = pm.queryIntentActivities(mainIntent, 0)
            val entries = resolved
                .filter { it.activityInfo.packageName != context.packageName }
                .distinctBy { it.activityInfo.packageName }
                .mapNotNull { ri ->
                    try {
                        AppEntry(
                            label = ri.loadLabel(pm).toString(),
                            packageName = ri.activityInfo.packageName,
                            icon = ri.loadIcon(pm)
                        )
                    } catch (_: Throwable) {
                        null
                    }
                }
                .sortedBy { it.label.lowercase() }

            mainHandler.post {
                if (dialog.isShowing) {
                    adapter.submit(entries)
                }
            }
        }
    }

    private class AppsAdapter(
        private val textColor: Int,
        private val onClick: (AppEntry) -> Unit
    ) : RecyclerView.Adapter<AppsAdapter.VH>() {

        private var items: List<AppEntry> = emptyList()

        fun submit(list: List<AppEntry>) {
            items = list
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_app_tile, parent, false)
            return VH(v)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.icon.setImageDrawable(item.icon)
            holder.name.text = item.label
            holder.name.setTextColor(textColor)
            holder.itemView.setOnClickListener { onClick(item) }
        }

        override fun getItemCount(): Int = items.size

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val icon: ImageView = v.findViewById(R.id.ivAppIcon)
            val name: TextView = v.findViewById(R.id.tvAppName)
        }
    }
}
