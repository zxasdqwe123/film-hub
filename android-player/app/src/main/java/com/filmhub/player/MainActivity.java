package com.filmhub.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;

import java.util.ArrayList;
import java.util.List;

/**
 * FilmHub 0.2 影视主界面(暗黑影院风, 兼容手机触控与电视遥控器):
 * - 首页(发现): 站点切换 + 搜索框 + 分类标签 + 3列海报墙 + 翻页
 * - 历史: 观看历史与断点续播
 * - 网盘: 浏览自己夸克网盘 / 粘贴夸克分享链接多线程播放
 * - 设置: TVBox 配置订阅地址 / MacCMS 接口 + 夸克 Cookie + 多线程数(16/32/64/128)
 */
public class MainActivity extends Activity {
    private static final String DEFAULT_CONFIG = "https://film.i31.us.ci/tvbox/config.json";

    private SharedPreferences sp;
    private FrameLayout contentHost;
    private final TextView[] navTabs = new TextView[4];
    private int currentTab = 0;

    // 首页状态
    private final List<SourceClient.Site> sites = new ArrayList<>();
    private int activeSiteIdx = 0;
    private final List<SourceClient.Category> categories = new ArrayList<>();
    private Integer activeTypeId = null;
    private String activeKeyword = "";
    private int currentPage = 1;
    private int pageCount = 1;
    private final List<SourceClient.Vod> vodList = new ArrayList<>();

    private TextView siteBadge, homeStatus, btnLoadMore;
    private EditText searchInput;
    private LinearLayout categoryBar;
    private VodAdapter vodAdapter;

    // 历史页
    private LinearLayout historyListContainer;

    // 网盘页
    private EditText shareInput, passcodeInput;
    private TextView driveStatus;

    // 设置页
    private EditText cfgUrlInput, cookieInput, threadsInput;
    private TextView settingsStatus;

    private View[] tabViews = new View[4];

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sp = getSharedPreferences("film_player", MODE_PRIVATE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiUtil.BG_DARK);

        contentHost = new FrameLayout(this);
        root.addView(contentHost, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 底部导航栏
        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setBackgroundColor(UiUtil.BG_SURFACE);
        int bp = UiUtil.dp(this, 6);
        bottomBar.setPadding(bp, bp, bp, bp);

        String[] labels = {"发现", "历史", "网盘", "设置"};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            TextView tv = new TextView(this);
            tv.setText(labels[i]);
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(14);
            tv.setPadding(0, UiUtil.dp(this, 10), 0, UiUtil.dp(this, 10));
            tv.setFocusable(true);
            tv.setOnClickListener(v -> switchTab(idx));
            navTabs[i] = tv;
            bottomBar.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        root.addView(bottomBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        tabViews[0] = buildHomeView();
        tabViews[1] = buildHistoryView();
        tabViews[2] = buildDriveView();
        tabViews[3] = buildSettingsView();
        for (View v : tabViews) {
            v.setVisibility(View.GONE);
            contentHost.addView(v, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }

        setContentView(root);
        switchTab(0);
        loadSourceConfig(getConfigUrl(), false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (currentTab == 1) refreshHistory();
    }

    private void switchTab(int idx) {
        currentTab = idx;
        for (int i = 0; i < 4; i++) {
            tabViews[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
            boolean active = i == idx;
            navTabs[i].setTextColor(active ? Color.WHITE : UiUtil.TEXT_SECONDARY);
            navTabs[i].setBackground(active
                    ? UiUtil.roundRect(UiUtil.ACCENT, UiUtil.dp(this, 10))
                    : UiUtil.focusableCard(this, UiUtil.BG_SURFACE, 10));
        }
        if (idx == 1) refreshHistory();
    }

    // ==================== Tab 0: 首页海报墙 ====================
    private View buildHomeView() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = UiUtil.dp(this, 12);
        box.setPadding(p, p, p, 0);

        // 顶部栏: 标题 + 站点切换
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView brand = new TextView(this);
        brand.setText("FilmHub");
        brand.setTextColor(Color.WHITE);
        brand.setTextSize(20);
        topRow.addView(brand, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        siteBadge = new TextView(this);
        siteBadge.setText("加载源中...");
        siteBadge.setTextColor(UiUtil.TEXT_PRIMARY);
        siteBadge.setTextSize(12);
        siteBadge.setPadding(UiUtil.dp(this, 12), UiUtil.dp(this, 6), UiUtil.dp(this, 12), UiUtil.dp(this, 6));
        siteBadge.setBackground(UiUtil.focusableCard(this, UiUtil.BG_CARD, 16));
        siteBadge.setFocusable(true);
        siteBadge.setOnClickListener(v -> showSitePicker());
        topRow.addView(siteBadge);
        box.addView(topRow);

        // 搜索栏
        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srLp.topMargin = UiUtil.dp(this, 10);

        searchInput = makeDarkEdit("搜索电影 / 剧集 / 动漫...", "");
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchInput.setOnEditorActionListener((v, actionId, event) -> {
            triggerSearch();
            return true;
        });
        searchRow.addView(searchInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView searchBtn = new TextView(this);
        searchBtn.setText("搜索");
        searchBtn.setTextColor(Color.WHITE);
        searchBtn.setTextSize(13);
        searchBtn.setPadding(UiUtil.dp(this, 16), UiUtil.dp(this, 10), UiUtil.dp(this, 16), UiUtil.dp(this, 10));
        searchBtn.setBackground(UiUtil.primaryButtonBg(this));
        searchBtn.setFocusable(true);
        searchBtn.setOnClickListener(v -> triggerSearch());
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sbLp.leftMargin = UiUtil.dp(this, 8);
        searchRow.addView(searchBtn, sbLp);
        box.addView(searchRow, srLp);

        // 分类标签栏
        HorizontalScrollView catScroll = new HorizontalScrollView(this);
        catScroll.setHorizontalScrollBarEnabled(false);
        categoryBar = new LinearLayout(this);
        categoryBar.setOrientation(LinearLayout.HORIZONTAL);
        categoryBar.setPadding(0, UiUtil.dp(this, 10), 0, UiUtil.dp(this, 8));
        catScroll.addView(categoryBar);
        box.addView(catScroll);

        homeStatus = new TextView(this);
        homeStatus.setTextColor(UiUtil.TEXT_SECONDARY);
        homeStatus.setTextSize(12);
        homeStatus.setPadding(0, 0, 0, UiUtil.dp(this, 6));
        box.addView(homeStatus);

        // 3列海报墙
        RecyclerView rv = new RecyclerView(this);
        rv.setLayoutManager(new GridLayoutManager(this, 3));
        vodAdapter = new VodAdapter();
        rv.setAdapter(vodAdapter);
        box.addView(rv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 底部加载更多
        btnLoadMore = new TextView(this);
        btnLoadMore.setText("加载下一页");
        btnLoadMore.setGravity(Gravity.CENTER);
        btnLoadMore.setTextColor(UiUtil.TEXT_PRIMARY);
        btnLoadMore.setTextSize(13);
        btnLoadMore.setPadding(0, UiUtil.dp(this, 10), 0, UiUtil.dp(this, 10));
        btnLoadMore.setBackground(UiUtil.focusableCard(this, UiUtil.BG_CARD, 8));
        btnLoadMore.setVisibility(View.GONE);
        btnLoadMore.setFocusable(true);
        btnLoadMore.setOnClickListener(v -> fetchVodPage(currentPage + 1, true));
        LinearLayout.LayoutParams lmLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lmLp.topMargin = UiUtil.dp(this, 6);
        lmLp.bottomMargin = UiUtil.dp(this, 6);
        box.addView(btnLoadMore, lmLp);

        return box;
    }

    private void triggerSearch() {
        activeKeyword = searchInput.getText().toString().trim();
        activeTypeId = null;
        renderCategories();
        fetchVodPage(1, false);
    }

    private void showSitePicker() {
        if (sites.isEmpty()) {
            switchTab(3);
            return;
        }
        String[] names = new String[sites.size()];
        for (int i = 0; i < sites.size(); i++) names[i] = sites.get(i).name;
        new AlertDialog.Builder(this)
                .setTitle("切换片源站点")
                .setItems(names, (d, i) -> {
                    activeSiteIdx = i;
                    activeTypeId = null;
                    activeKeyword = "";
                    searchInput.setText("");
                    siteBadge.setText(sites.get(i).name + " ▾");
                    fetchVodPage(1, false);
                })
                .show();
    }

    private void loadSourceConfig(String url, boolean toastResult) {
        homeStatus.setText("正在加载片源配置...");
        if (settingsStatus != null) settingsStatus.setText("正在加载配置: " + url);
        new Thread(() -> {
            try {
                List<SourceClient.Site> loaded = SourceClient.loadSites(url);
                runOnUiThread(() -> {
                    sites.clear();
                    sites.addAll(loaded);
                    activeSiteIdx = 0;
                    siteBadge.setText(sites.get(0).name + " ▾");
                    if (settingsStatus != null) {
                        settingsStatus.setText("配置加载成功，共 " + sites.size() + " 个标准站点");
                    }
                    if (toastResult) {
                        Toast.makeText(this, "已加载 " + sites.size() + " 个站点", Toast.LENGTH_SHORT).show();
                    }
                    fetchVodPage(1, false);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    siteBadge.setText("未加载源 ▾");
                    homeStatus.setText("源加载失败: " + e.getMessage() + "\n可切到“设置”填入 TVBox/MacCMS 源，或切到“网盘”直接播夸克视频。");
                    if (settingsStatus != null) settingsStatus.setText("加载失败: " + e.getMessage());
                });
            }
        }).start();
    }

    private void fetchVodPage(int page, boolean append) {
        if (sites.isEmpty()) return;
        final SourceClient.Site site = sites.get(activeSiteIdx);
        homeStatus.setText(activeKeyword.isEmpty() ? "正在加载片单..." : ("正在搜索 “" + activeKeyword + "” ..."));
        new Thread(() -> {
            try {
                SourceClient.PageResult pr = SourceClient.list(site.api, activeTypeId, activeKeyword, page);
                runOnUiThread(() -> {
                    currentPage = pr.page;
                    pageCount = pr.pageCount;
                    if (!pr.categories.isEmpty() && categories.isEmpty()) {
                        categories.addAll(pr.categories);
                        renderCategories();
                    } else if (!append && !pr.categories.isEmpty()) {
                        categories.clear();
                        categories.addAll(pr.categories);
                        renderCategories();
                    }
                    if (!append) vodList.clear();
                    vodList.addAll(pr.list);
                    vodAdapter.notifyDataSetChanged();
                    btnLoadMore.setVisibility(currentPage < pageCount ? View.VISIBLE : View.GONE);
                    if (vodList.isEmpty()) {
                        homeStatus.setText(activeKeyword.isEmpty()
                                ? "当前源暂无影片（如果是自建服务器，可先往库里加片，或在“设置”里换你的 TVBox 源）。"
                                : "没有搜到与 “" + activeKeyword + "” 相关的影片。");
                    } else {
                        homeStatus.setText(site.name + " · 共 " + pr.total + " 部 (第 " + currentPage + "/" + pageCount + " 页)");
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> homeStatus.setText("请求片源失败: " + e.getMessage()));
            }
        }).start();
    }

    private void renderCategories() {
        categoryBar.removeAllViews();
        addCatChip(null, "全部");
        for (SourceClient.Category c : categories) {
            addCatChip(c.id, c.name);
        }
    }

    private void addCatChip(Integer id, String name) {
        boolean active = (id == null && activeTypeId == null) || (id != null && id.equals(activeTypeId));
        TextView tv = new TextView(this);
        tv.setText(name);
        tv.setTextSize(13);
        tv.setPadding(UiUtil.dp(this, 14), UiUtil.dp(this, 6), UiUtil.dp(this, 14), UiUtil.dp(this, 6));
        tv.setTextColor(active ? Color.WHITE : UiUtil.TEXT_SECONDARY);
        tv.setBackground(active
                ? UiUtil.roundRect(UiUtil.ACCENT, UiUtil.dp(this, 16))
                : UiUtil.focusableCard(this, UiUtil.BG_SURFACE, 16));
        tv.setFocusable(true);
        tv.setOnClickListener(v -> {
            activeTypeId = id;
            activeKeyword = "";
            searchInput.setText("");
            renderCategories();
            fetchVodPage(1, false);
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = UiUtil.dp(this, 8);
        categoryBar.addView(tv, lp);
    }

    private class VodAdapter extends RecyclerView.Adapter<VodAdapter.VH> {
        class VH extends RecyclerView.ViewHolder {
            ImageView poster;
            TextView badge, name;
            VH(LinearLayout item) {
                super(item);
                FrameLayout picWrap = (FrameLayout) item.getChildAt(0);
                poster = (ImageView) picWrap.getChildAt(0);
                badge = (TextView) picWrap.getChildAt(1);
                name = (TextView) item.getChildAt(1);
            }
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LinearLayout card = new LinearLayout(parent.getContext());
            card.setOrientation(LinearLayout.VERTICAL);
            int m = UiUtil.dp(parent.getContext(), 5);
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(m, m, m, UiUtil.dp(parent.getContext(), 10));
            card.setLayoutParams(lp);
            card.setPadding(UiUtil.dp(parent.getContext(), 4), UiUtil.dp(parent.getContext(), 4),
                    UiUtil.dp(parent.getContext(), 4), UiUtil.dp(parent.getContext(), 6));
            card.setBackground(UiUtil.focusableCard(parent.getContext(), UiUtil.BG_SURFACE, 10));
            card.setFocusable(true);

            FrameLayout picWrap = new FrameLayout(parent.getContext());
            ImageView iv = new ImageView(parent.getContext());
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackground(UiUtil.roundRect(UiUtil.BG_CARD, UiUtil.dp(parent.getContext(), 8)));
            picWrap.addView(iv, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, UiUtil.dp(parent.getContext(), 150)));

            TextView badge = new TextView(parent.getContext());
            badge.setTextColor(Color.WHITE);
            badge.setTextSize(10);
            badge.setBackground(UiUtil.roundRect(0xBB000000, UiUtil.dp(parent.getContext(), 6)));
            badge.setPadding(UiUtil.dp(parent.getContext(), 6), UiUtil.dp(parent.getContext(), 2),
                    UiUtil.dp(parent.getContext(), 6), UiUtil.dp(parent.getContext(), 2));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.gravity = Gravity.BOTTOM | Gravity.END;
            blp.setMargins(4, 4, 6, 6);
            picWrap.addView(badge, blp);

            card.addView(picWrap, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            TextView tv = new TextView(parent.getContext());
            tv.setTextColor(UiUtil.TEXT_PRIMARY);
            tv.setTextSize(13);
            tv.setMaxLines(1);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setPadding(UiUtil.dp(parent.getContext(), 2), UiUtil.dp(parent.getContext(), 6),
                    UiUtil.dp(parent.getContext(), 2), 0);
            card.addView(tv);

            return new VH(card);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            SourceClient.Vod v = vodList.get(pos);
            h.name.setText(v.name);
            if (v.remarks != null && !v.remarks.isEmpty()) {
                h.badge.setVisibility(View.VISIBLE);
                h.badge.setText(v.remarks);
            } else {
                h.badge.setVisibility(View.GONE);
            }
            if (v.pic != null && !v.pic.isEmpty()) {
                Glide.with(MainActivity.this)
                        .load(v.pic)
                        .transform(new RoundedCorners(UiUtil.dp(MainActivity.this, 8)))
                        .into(h.poster);
            } else {
                h.poster.setImageDrawable(null);
            }
            h.itemView.setOnClickListener(view -> {
                if (sites.isEmpty()) return;
                Intent it = new Intent(MainActivity.this, DetailActivity.class);
                it.putExtra("siteApi", sites.get(activeSiteIdx).api);
                it.putExtra("vodId", v.id);
                it.putExtra("name", v.name);
                it.putExtra("pic", v.pic);
                startActivity(it);
            });
        }

        @Override
        public int getItemCount() {
            return vodList.size();
        }
    }

    // ==================== Tab 1: 观看历史 ====================
    private View buildHistoryView() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = UiUtil.dp(this, 16);
        box.setPadding(p, p, p, p);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("最近观看");
        title.setTextColor(Color.WHITE);
        title.setTextSize(19);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView clearBtn = new TextView(this);
        clearBtn.setText("清空");
        clearBtn.setTextColor(UiUtil.TEXT_SECONDARY);
        clearBtn.setTextSize(13);
        clearBtn.setPadding(UiUtil.dp(this, 12), UiUtil.dp(this, 6), UiUtil.dp(this, 12), UiUtil.dp(this, 6));
        clearBtn.setBackground(UiUtil.focusableCard(this, UiUtil.BG_CARD, 8));
        clearBtn.setFocusable(true);
        clearBtn.setOnClickListener(v -> {
            HistoryStore.clear(this);
            refreshHistory();
        });
        header.addView(clearBtn);
        box.addView(header);

        ScrollView sv = new ScrollView(this);
        historyListContainer = new LinearLayout(this);
        historyListContainer.setOrientation(LinearLayout.VERTICAL);
        historyListContainer.setPadding(0, UiUtil.dp(this, 12), 0, UiUtil.dp(this, 12));
        sv.addView(historyListContainer);
        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return box;
    }

    private void refreshHistory() {
        historyListContainer.removeAllViews();
        List<HistoryStore.Entry> list = HistoryStore.load(this);
        if (list.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("还没有观看记录");
            empty.setTextColor(UiUtil.TEXT_SECONDARY);
            empty.setTextSize(14);
            empty.setPadding(0, UiUtil.dp(this, 24), 0, 0);
            historyListContainer.addView(empty);
            return;
        }
        for (HistoryStore.Entry e : list) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(UiUtil.dp(this, 14), UiUtil.dp(this, 12), UiUtil.dp(this, 14), UiUtil.dp(this, 12));
            row.setBackground(UiUtil.focusableCard(this, UiUtil.BG_SURFACE, 10));
            row.setFocusable(true);

            TextView t = new TextView(this);
            t.setText(e.title + (e.episodeName != null && !e.episodeName.isEmpty() ? " · " + e.episodeName : ""));
            t.setTextColor(UiUtil.TEXT_PRIMARY);
            t.setTextSize(15);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);

            TextView sub = new TextView(this);
            String dur = e.durationMs > 0 ? (" / " + HistoryStore.formatMs(e.durationMs)) : "";
            sub.setText("上次看到 " + HistoryStore.formatMs(e.positionMs) + dur);
            sub.setTextColor(UiUtil.TEXT_SECONDARY);
            sub.setTextSize(12);
            sub.setPadding(0, UiUtil.dp(this, 4), 0, 0);

            row.addView(t);
            row.addView(sub);
            row.setOnClickListener(v -> {
                if (e.siteApi != null && !e.siteApi.isEmpty() && e.vodId != null && !e.vodId.isEmpty()) {
                    Intent it = new Intent(this, DetailActivity.class);
                    it.putExtra("siteApi", e.siteApi);
                    it.putExtra("vodId", e.vodId);
                    it.putExtra("name", e.title);
                    it.putExtra("pic", e.pic);
                    startActivity(it);
                } else {
                    switchTab(2);
                    Toast.makeText(this, "网盘直链已过期，请在“网盘”中重新点开该视频（会自动续播进度）", Toast.LENGTH_LONG).show();
                }
            });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = UiUtil.dp(this, 10);
            historyListContainer.addView(row, lp);
        }
    }

    // ==================== Tab 2: 夸克网盘直播 ====================
    private View buildDriveView() {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = UiUtil.dp(this, 16);
        box.setPadding(p, p, p, p);

        TextView title = new TextView(this);
        title.setText("夸克网盘直播 (多线程加速)");
        title.setTextColor(Color.WHITE);
        title.setTextSize(19);
        title.setPadding(0, 0, 0, UiUtil.dp(this, 14));
        box.addView(title);

        Button btnMine = makePrimaryButton("浏览我的夸克网盘并播放");
        box.addView(btnMine);

        TextView sep = new TextView(this);
        sep.setText("或粘贴夸克分享链接（优先免转存，失败自动临时转存+播完清理）：");
        sep.setTextColor(UiUtil.TEXT_SECONDARY);
        sep.setTextSize(13);
        sep.setPadding(0, UiUtil.dp(this, 20), 0, UiUtil.dp(this, 8));
        box.addView(sep);

        shareInput = makeDarkEdit("https://pan.quark.cn/s/xxxx", sp.getString("share", ""));
        passcodeInput = makeDarkEdit("提取码 (没有可留空)", sp.getString("passcode", ""));
        box.addView(shareInput);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pp.topMargin = UiUtil.dp(this, 10);
        box.addView(passcodeInput, pp);

        Button btnShare = makePrimaryButton("解析分享链接并播放");
        box.addView(btnShare);

        driveStatus = new TextView(this);
        driveStatus.setTextColor(UiUtil.TEXT_SECONDARY);
        driveStatus.setTextSize(13);
        driveStatus.setPadding(0, UiUtil.dp(this, 14), 0, 0);
        driveStatus.setText("Cookie 与线程数请在“设置”页管理。");
        box.addView(driveStatus);

        btnMine.setOnClickListener(v -> startBrowseMine());
        btnShare.setOnClickListener(v -> startBrowseShare());

        sv.addView(box);
        return sv;
    }

    private void startBrowseMine() {
        String ck = getCookie();
        if (ck.isEmpty()) {
            driveStatus.setText("请先到“设置”页填入夸克 Cookie");
            return;
        }
        browseMineDir(new QuarkClient(ck), "0", "我的夸克网盘");
    }

    private void browseMineDir(QuarkClient q, String dirFid, String title) {
        driveStatus.setText("正在加载目录: " + title + " ...");
        new Thread(() -> {
            try {
                List<QuarkClient.Item> items = q.listMine(dirFid);
                runOnUiThread(() -> {
                    if (items.isEmpty()) {
                        driveStatus.setText("该目录下没有视频或文件夹");
                        return;
                    }
                    showQuarkPicker(title, items, it -> {
                        if (it.dir) {
                            browseMineDir(q, it.fid, it.name);
                        } else {
                            driveStatus.setText("正在获取直链: " + it.name + " ...");
                            new Thread(() -> {
                                try {
                                    QuarkClient.PlayTarget pt = q.resolveOwnFile(it);
                                    runOnUiThread(() -> launchQuarkPlayer("quark|" + it.fid, pt));
                                } catch (Exception e) {
                                    runOnUiThread(() -> driveStatus.setText("取链失败: " + e.getMessage()));
                                }
                            }).start();
                        }
                    });
                });
            } catch (Exception e) {
                runOnUiThread(() -> driveStatus.setText("加载失败: " + e.getMessage()));
            }
        }).start();
    }

    private void startBrowseShare() {
        String ck = getCookie();
        String sh = shareInput.getText().toString().trim();
        String pass = passcodeInput.getText().toString().trim();
        sp.edit().putString("share", sh).putString("passcode", pass).apply();
        if (ck.isEmpty() || sh.isEmpty()) {
            driveStatus.setText("请先在“设置”填好夸克 Cookie，并输入分享链接");
            return;
        }
        driveStatus.setText("正在解析分享链接...");
        QuarkClient q = new QuarkClient(ck);
        new Thread(() -> {
            try {
                String[] tk = q.shareToken(sh, pass);
                browseShareDir(q, tk[0], tk[1], "0", "分享内容");
            } catch (Exception e) {
                runOnUiThread(() -> driveStatus.setText("解析分享失败: " + e.getMessage()));
            }
        }).start();
    }

    private void browseShareDir(QuarkClient q, String pwd, String stoken, String dirFid, String title) {
        runOnUiThread(() -> driveStatus.setText("正在加载分享目录: " + title + " ..."));
        new Thread(() -> {
            try {
                List<QuarkClient.Item> items = q.listShare(pwd, stoken, dirFid);
                runOnUiThread(() -> {
                    if (items.isEmpty()) {
                        driveStatus.setText("分享目录下没有视频或文件夹");
                        return;
                    }
                    showQuarkPicker(title, items, it -> {
                        if (it.dir) {
                            browseShareDir(q, pwd, stoken, it.fid, it.name);
                        } else {
                            driveStatus.setText("正在获取直链(优先免转存): " + it.name + " ...");
                            new Thread(() -> {
                                try {
                                    QuarkClient.PlayTarget pt = q.resolveShareFile(pwd, stoken, it);
                                    runOnUiThread(() -> launchQuarkPlayer("share|" + pwd + "|" + it.fid, pt));
                                } catch (Exception e) {
                                    runOnUiThread(() -> driveStatus.setText("取链失败: " + e.getMessage()));
                                }
                            }).start();
                        }
                    });
                });
            } catch (Exception e) {
                runOnUiThread(() -> driveStatus.setText("加载分享失败: " + e.getMessage()));
            }
        }).start();
    }

    private interface QuarkPick { void onPick(QuarkClient.Item it); }

    private void showQuarkPicker(String title, List<QuarkClient.Item> items, QuarkPick cb) {
        List<String> labels = new ArrayList<>();
        for (QuarkClient.Item it : items) {
            labels.add(it.dir ? ("[文件夹] " + it.name) : (it.name + " (" + (it.size / 1048576) + " MB)"));
        }
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(labels.toArray(new String[0]), (d, i) -> cb.onPick(items.get(i)))
                .show();
    }

    private void launchQuarkPlayer(String historyId, QuarkClient.PlayTarget pt) {
        driveStatus.setText("已启动播放: " + pt.name);
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra("url", pt.url);
        intent.putExtra("cookie", pt.cookie);
        intent.putExtra("size", pt.size);
        intent.putExtra("title", pt.name);
        intent.putExtra("historyId", historyId);
        intent.putExtra("threads", getThreads());
        intent.putExtra("cleanupFid", pt.cleanupFid);
        intent.putExtra("viaNoSave", pt.viaNoSave);
        intent.putExtra("useProxy", true);
        startActivity(intent);
    }

    // ==================== Tab 3: 设置页 ====================
    private View buildSettingsView() {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = UiUtil.dp(this, 16);
        box.setPadding(p, p, p, p);

        TextView title = new TextView(this);
        title.setText("设置");
        title.setTextColor(Color.WHITE);
        title.setTextSize(19);
        title.setPadding(0, 0, 0, UiUtil.dp(this, 14));
        box.addView(title);

        box.addView(makeLabel("TVBox 配置订阅地址 或 MacCMS JSON 接口"));
        cfgUrlInput = makeDarkEdit(DEFAULT_CONFIG, getConfigUrl());
        box.addView(cfgUrlInput);

        box.addView(makeLabel("夸克 Cookie（仅保存在本机，不会上传到服务器）"));
        cookieInput = makeDarkEdit("粘贴你的夸克 Cookie", getCookie());
        box.addView(cookieInput);

        box.addView(makeLabel("多线程代理并发数（推荐 32 或 64，范围 1~128）"));
        threadsInput = makeDarkEdit("32", String.valueOf(getThreads()));
        threadsInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        box.addView(threadsInput);

        // 快捷线程档位
        LinearLayout presetRow = new LinearLayout(this);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prLp.topMargin = UiUtil.dp(this, 8);
        for (int preset : new int[]{16, 32, 64, 128}) {
            TextView chip = new TextView(this);
            chip.setText(preset + " 线程");
            chip.setGravity(Gravity.CENTER);
            chip.setTextColor(UiUtil.TEXT_PRIMARY);
            chip.setTextSize(12);
            chip.setPadding(0, UiUtil.dp(this, 8), 0, UiUtil.dp(this, 8));
            chip.setBackground(UiUtil.focusableCard(this, UiUtil.BG_CARD, 8));
            chip.setFocusable(true);
            chip.setOnClickListener(v -> threadsInput.setText(String.valueOf(preset)));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            clp.rightMargin = UiUtil.dp(this, 6);
            presetRow.addView(chip, clp);
        }
        box.addView(presetRow, prLp);

        Button btnSave = makePrimaryButton("保存设置并刷新片源");
        btnSave.setOnClickListener(v -> {
            String cfg = cfgUrlInput.getText().toString().trim();
            if (cfg.isEmpty()) cfg = DEFAULT_CONFIG;
            String ck = cookieInput.getText().toString().trim();
            String th = threadsInput.getText().toString().trim();
            sp.edit()
                    .putString("config_url", cfg)
                    .putString("cookie", ck)
                    .putString("threads", th.isEmpty() ? "32" : th)
                    .apply();
            loadSourceConfig(cfg, true);
        });
        box.addView(btnSave);

        settingsStatus = new TextView(this);
        settingsStatus.setTextColor(UiUtil.TEXT_SECONDARY);
        settingsStatus.setTextSize(12);
        settingsStatus.setPadding(0, UiUtil.dp(this, 14), 0, 0);
        settingsStatus.setText("FilmHub 0.2 · 播放器缓冲上限 120s · 内置 HTTP/1.1 多线程代理");
        box.addView(settingsStatus);

        sv.addView(box);
        return sv;
    }

    private TextView makeLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(UiUtil.TEXT_SECONDARY);
        tv.setTextSize(12);
        tv.setPadding(0, UiUtil.dp(this, 12), 0, UiUtil.dp(this, 6));
        return tv;
    }

    private EditText makeDarkEdit(String hint, String val) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(0xFF6B7280);
        e.setTextColor(UiUtil.TEXT_PRIMARY);
        e.setTextSize(14);
        e.setText(val);
        e.setSingleLine(true);
        e.setPadding(UiUtil.dp(this, 12), UiUtil.dp(this, 10), UiUtil.dp(this, 12), UiUtil.dp(this, 10));
        e.setBackground(UiUtil.focusableCard(this, UiUtil.BG_SURFACE, 8));
        return e;
    }

    private Button makePrimaryButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setAllCaps(false);
        b.setBackground(UiUtil.primaryButtonBg(this));
        b.setFocusable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = UiUtil.dp(this, 14);
        b.setLayoutParams(lp);
        return b;
    }

    private String getConfigUrl() {
        return sp.getString("config_url", DEFAULT_CONFIG);
    }

    private String getCookie() {
        return sp.getString("cookie", "").trim();
    }

    private int getThreads() {
        try {
            return Math.min(128, Math.max(1, Integer.parseInt(sp.getString("threads", "32").trim())));
        } catch (Exception e) {
            return 32;
        }
    }
}
