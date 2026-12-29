package com.fongmi.android.tv.ui.adapter;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Class;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.databinding.AdapterTypeBinding;
import com.fongmi.android.tv.utils.ResUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class TypeAdapter extends RecyclerView.Adapter<TypeAdapter.ViewHolder> {

    private final OnClickListener listener;
    private final List<Class> mItems;
    /** 分类栏最前面要不要补一个「推荐」：站点自己给了首页内容（有 list）时才有意义。 */
    private boolean homeEnabled = true;

    public TypeAdapter(OnClickListener listener) {
        this.listener = listener;
        this.mItems = new ArrayList<>();
    }

    public interface OnClickListener {

        void onItemClick(int position, Class item);
    }

    private Class home() {
        Class type = new Class();
        type.setTypeName(ResUtil.getString(R.string.vod_home));
        type.setTypeId("home");
        return type;
    }

    /**
     * 分类栏首项「推荐」的开关。
     *
     * <p>它存在的意义是让「规则只给分类、首页内容单列」的站能回到首页那一屏；海阔这类
     * 由脚本自己 push 分类的源，首页内容本来就挂在它自己的分类下（第一项通常就叫
     * 「精选推荐」），再补一个「推荐」就是宿主凭空多造一个分类，和站点自己的分类并排出现。
     *
     * @param enabled false 时不再插入首项，分类栏就是规则给的那几项
     */
    public void setHomeEnabled(boolean enabled) {
        this.homeEnabled = enabled;
    }

    public void clear() {
        setItems(Result.empty());
    }

    public void setItems(Result result) {
        mItems.clear();
        mItems.addAll(result.getTypes());
        if (homeEnabled && !result.getList().isEmpty()) mItems.add(0, home());
        selectItem(0);
        notifyDataSetChanged();
    }

    private void selectItem(int position) {
        for (int i = 0; i < mItems.size(); i++) mItems.get(i).setSelected(i == position);
    }

    public void setSelected(int position) {
        if (position < 0 || position >= mItems.size()) return;
        selectItem(position);
        notifyItemRangeChanged(0, mItems.size());
    }

    public List<Class> getItems() {
        return Collections.unmodifiableList(mItems);
    }

    public Class get(int position) {
        return mItems.get(position);
    }

    @Override
    public int getItemCount() {
        return mItems.size();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new ViewHolder(AdapterTypeBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        Class item = mItems.get(position);
        holder.binding.text.setText(item.getTypeName());
        holder.binding.text.setSelected(item.isSelected());
        holder.binding.text.setOnClickListener(v -> listener.onItemClick(position, item));
    }

    public class ViewHolder extends RecyclerView.ViewHolder {

        private final AdapterTypeBinding binding;

        ViewHolder(@NonNull AdapterTypeBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
