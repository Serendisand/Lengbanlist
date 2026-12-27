package org.leng.command;

import org.bukkit.command.Command;

import java.util.AbstractMap;
import java.util.Collection;
import java.util.Map;
import java.util.Set;

final class CommandNameFilter extends AbstractMap<String, Command> {

    private final Map<String, Command> delegate;
    private final CommandRegistry registry;

    CommandNameFilter(Map<String, Command> delegate, CommandRegistry registry) {
        this.delegate = delegate;
        this.registry = registry;
    }

    @Override
    public Command get(Object key) {
        return delegate.get(key);
    }

    @Override
    public boolean containsKey(Object key) {
        return delegate.containsKey(key);
    }

    @Override
    public Set<Entry<String, Command>> entrySet() {
        return delegate.entrySet();
    }

    @Override
    public int size() {
        return delegate.size();
    }

    @Override
    public boolean isEmpty() {
        return delegate.isEmpty();
    }

    @Override
    public Set<String> keySet() {
        return delegate.keySet();
    }

    @Override
    public Collection<Command> values() {
        return delegate.values();
    }

    @Override
    public void clear() {
        delegate.clear();
    }

    @Override
    public Command remove(Object key) {
        return delegate.remove(key);
    }

    @Override
    public Command put(String key, Command value) {
        if (value == null) {
            return delegate.put(key, null);
        }
        Command ours = registry.ownedCommand(key);
        if (ours != null && ours != value) {
            delegate.put(key, ours);
            registry.reportRejectedRegistration(key, value);
            return ours;
        }
        return delegate.put(key, value);
    }

    @Override
    public void putAll(Map<? extends String, ? extends Command> map) {
        for (Map.Entry<? extends String, ? extends Command> entry : map.entrySet()) {
            put(entry.getKey(), entry.getValue());
        }
    }
}
