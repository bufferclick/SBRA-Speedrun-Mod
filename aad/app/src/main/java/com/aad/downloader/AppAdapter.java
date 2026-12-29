package com.aad.downloader;

import android.content.Context;
import android.graphics.Color;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

class AppAdapter extends BaseAdapter {
    private final Context context;
    private List<AppItem> items = new ArrayList<>();
    private AppItem selected;

    AppAdapter(Context context) {
        this.context = context;
    }

    void setItems(List<AppItem> items, AppItem selected) {
        this.items = items;
        this.selected = selected;
        notifyDataSetChanged();
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Override
    public AppItem getItem(int position) {
        return items.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        View view = convertView;
        if (view == null) {
            view = LayoutInflater.from(context).inflate(R.layout.item_app, parent, false);
        }
        AppItem item = items.get(position);

        ImageView icon = view.findViewById(R.id.app_icon);
        if (item.icon != null) {
            icon.setImageBitmap(item.icon);
        } else {
            icon.setImageResource(android.R.drawable.sym_def_app_icon);
        }

        TextView title = view.findViewById(R.id.app_title);
        title.setText(item.label);

        TextView subtitle = view.findViewById(R.id.app_package);
        subtitle.setText(item.packageName);

        TextView detail = view.findViewById(R.id.app_detail);
        StringBuilder sb = new StringBuilder();
        sb.append("v").append(item.versionName);
        sb.append("  •  ").append(MainActivity.formatSize(item.sizeBytes));
        if (item.splitDirs != null && item.splitDirs.length > 0) {
            sb.append("  •  split APKs: ").append(item.splitDirs.length);
        }
        if (item.systemApp) {
            sb.append("  •  system");
        }
        detail.setText(sb.toString());

        view.setBackgroundColor(item == selected ? Color.rgb(208, 226, 245) : Color.TRANSPARENT);
        return view;
    }
}
