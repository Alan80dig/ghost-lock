package com.flicklock.app

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class OnboardingAdapter : RecyclerView.Adapter<OnboardingAdapter.PageViewHolder>() {

    private val pages = listOf(
        Page(
            title = "FlickLock",
            subtitle = "Snap your screen shut",
            description = "FlickLock — утилита для блокировки экрана жестом «поворот экраном вниз».\n\nПросто, быстро, надёжно. Без кнопок и лишних движений."
        ),
        Page(
            title = "Работа в фоне",
            subtitle = "Чтобы защита не отключалась",
            description = "Разрешите FlickLock работать в фоне. Это особенно важно на Realme, Xiaomi, Vivo и других устройствах."
        ),
        Page(
            title = "Служба специальных возможностей",
            subtitle = "Одна функция — одна цель",
            description = "Служба используется только для блокировки экрана. Она не читает содержимое экрана и не собирает данные."
        ),
        Page(
            title = "Готово",
            subtitle = "Защита активна",
            description = "Вы можете настроить чувствительность жеста в любой момент."
        )
    )

    data class Page(val title: String, val subtitle: String, val description: String)

    class PageViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val title: TextView = view.findViewById(R.id.pageTitle)
        val subtitle: TextView = view.findViewById(R.id.pageSubtitle)
        val description: TextView = view.findViewById(R.id.pageDescription)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_onboarding_page, parent, false)
        return PageViewHolder(view)
    }

    override fun onBindViewHolder(holder: PageViewHolder, position: Int) {
        val page = pages[position]
        holder.title.text = page.title
        holder.subtitle.text = page.subtitle
        holder.description.text = page.description
    }

    override fun getItemCount(): Int = pages.size
}