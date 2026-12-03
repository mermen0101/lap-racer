package dev.laprace;

/**
 * Times as 8:04.199 (minutes, seconds, thousandths). Over an hour (race clock): 1:12:43.560.
 */
public final class Fmt {
	/**
	 * A number of laps in words, the ending as the language wants it: "1 круг", "3 круга", "5 кругов", "5,3 круга";
	 * "1 lap", "2 laps", "5.3 laps". Whole numbers without a decimal, the rest with one.
	 */
	public static String laps(double n) {
		boolean ru = net.minecraft.client.Minecraft.getInstance().getLanguageManager().getSelected().startsWith("ru");
		boolean whole = Math.abs(n - Math.rint(n)) < 1e-9;
		String num = whole ? Long.toString(Math.round(n)) : String.format(java.util.Locale.ROOT, "%.1f", n);
		if (ru) {
			num = num.replace('.', ',');
			String w;
			if (!whole) {
				w = "круга";
			} else {
				long k = Math.abs(Math.round(n)) % 100;
				w = k % 10 == 1 && k != 11 ? "круг" : k % 10 >= 2 && k % 10 <= 4 && (k < 12 || k > 14) ? "круга" : "кругов";
			}
			return num + " " + w;
		}
		return num + (whole && Math.round(n) == 1 ? " lap" : " laps");
	}

	private Fmt() {
	}

	/** Lap / race time; --:--.--- for none. */
	public static String gt(double seconds) {
		char minSep = ':';
		char dec = '.';
		if (seconds < 0 || Double.isNaN(seconds)) {
			return "--" + minSep + "--" + dec + "---";
		}
		long ms = Math.round(seconds * 1000);
		long h = ms / 3600000;
		long m = (ms / 60000) % 60;
		long rest = ms % 60000;
		StringBuilder sb = new StringBuilder(12);
		if (h > 0) {
			sb.append(h).append(':');
			if (m < 10) {
				sb.append('0');
			}
			sb.append(m).append(':');
		} else {
			sb.append(m).append(minSep);
		}
		long sec = rest / 1000;
		if (sec < 10) {
			sb.append('0');
		}
		sb.append(sec).append(dec);
		long milli = rest % 1000;
		if (milli < 100) {
			sb.append('0');
		}
		if (milli < 10) {
			sb.append('0');
		}
		return sb.append(milli).toString();
	}

	/** Old name kept for the chat messages. */
	public static String time(double seconds) {
		return gt(seconds);
	}

	/** +0.453 / -9.092 (minutes when over one). */
	public static String delta(double seconds) {
		if (Double.isNaN(seconds)) {
			return "";
		}
		String sign = seconds < 0 ? "-" : "+";
		double a = Math.abs(seconds);
		if (a >= 60) {
			return sign + gt(a);
		}
		long ms = Math.round(a * 1000);
		StringBuilder sb = new StringBuilder(8).append(sign).append(ms / 1000).append('.');
		long milli = ms % 1000;
		if (milli < 100) {
			sb.append('0');
		}
		if (milli < 10) {
			sb.append('0');
		}
		return sb.append(milli).toString();
	}
}
