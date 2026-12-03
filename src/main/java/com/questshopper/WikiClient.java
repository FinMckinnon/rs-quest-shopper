package com.questshopper;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Requests to the OSRS Wiki API. Everything runs on OkHttp's threads. */
class WikiClient
{
	private static final HttpUrl API = HttpUrl.get("https://oldschool.runescape.wiki/api.php");
	private static final int TITLES_PER_REQUEST = 50; // MediaWiki's limit for titles=

	private final OkHttpClient http;
	private final Gson gson;

	WikiClient(OkHttpClient http, Gson gson)
	{
		this.http = http;
		this.gson = gson;
	}

	/** Wikitext of many pages: requested title to [resolved title, wikitext]. Missing pages are left out. */
	CompletableFuture<Map<String, String[]>> pages(List<String> titles)
	{
		Map<String, String[]> out = new HashMap<>();
		List<CompletableFuture<Void>> batches = new ArrayList<>();
		for (int i = 0; i < titles.size(); i += TITLES_PER_REQUEST)
		{
			List<String> batch = titles.subList(i, Math.min(titles.size(), i + TITLES_PER_REQUEST));
			Map<String, String> params = new LinkedHashMap<>();
			params.put("action", "query");
			params.put("prop", "revisions");
			params.put("rvprop", "content");
			params.put("rvslots", "main");
			params.put("redirects", "1");
			params.put("titles", String.join("|", batch));
			batches.add(get(params).thenAccept(json ->
			{
				synchronized (out)
				{
					out.putAll(WikiParser.pages(json, batch));
				}
			}));
		}
		return CompletableFuture.allOf(batches.toArray(new CompletableFuture<?>[0])).thenApply(v -> out);
	}

	/** Every shop that sells an item, as a bucket response for {@link WikiParser#shops}. */
	CompletableFuture<JsonObject> shopsSelling(String item)
	{
		return bucket("bucket(\"storeline\").select(\"sold_by\",\"store_sell_price\",\"store_currency\",\"sold_item_json\")"
			+ ".where(\"sold_item\"," + quote(item) + ").limit(200).run()");
	}

	/** Every monster that drops an item, as a bucket response for {@link WikiParser#drops}. */
	CompletableFuture<JsonObject> monstersDropping(String item)
	{
		return bucket("bucket(\"dropsline\").select(\"page_name\",\"drop_json\")"
			+ ".where(\"item_name\"," + quote(item) + ").where(\"rare_drop_table\",false).limit(500).run()");
	}

	private static String quote(String value)
	{
		return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
	}

	private CompletableFuture<JsonObject> bucket(String query)
	{
		Map<String, String> params = new LinkedHashMap<>();
		params.put("action", "bucket");
		params.put("query", query);
		return get(params);
	}

	private CompletableFuture<JsonObject> get(Map<String, String> params)
	{
		HttpUrl.Builder url = API.newBuilder()
			.addQueryParameter("format", "json")
			.addQueryParameter("formatversion", "2");
		params.forEach(url::addQueryParameter);
		Request request = new Request.Builder()
			.url(url.build())
			.header("User-Agent", "Quest Shopper RuneLite plugin")
			.build();

		CompletableFuture<JsonObject> future = new CompletableFuture<>();
		http.newCall(request).enqueue(new Callback()
		{
			@Override
			public void onFailure(Call call, IOException e)
			{
				future.completeExceptionally(e);
			}

			@Override
			public void onResponse(Call call, Response response)
			{
				try (ResponseBody body = response.body())
				{
					if (!response.isSuccessful() || body == null)
					{
						throw new IOException("HTTP " + response.code());
					}
					future.complete(gson.fromJson(body.charStream(), JsonObject.class));
				}
				catch (Exception e)
				{
					future.completeExceptionally(e);
				}
			}
		});
		return future;
	}
}
